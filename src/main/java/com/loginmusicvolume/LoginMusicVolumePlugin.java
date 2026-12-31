package com.loginmusicvolume;

import com.google.inject.Provides;
import java.awt.Canvas;
import java.awt.Dimension;
import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.util.List;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.BufferProvider;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.MidiRequest;
import net.runelite.api.Point;
import net.runelite.api.events.BeforeRender;
import net.runelite.api.events.CanvasSizeChanged;
import net.runelite.api.events.ClientTick;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.PostClientTick;
import net.runelite.api.events.WidgetClosed;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.input.MouseAdapter;
import net.runelite.client.input.MouseManager;
import net.runelite.client.input.MouseWheelListener;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;

@Slf4j
@PluginDescriptor(
	name = "Login Music Volume",
	description = "Adjusts login screen music volume with an on-screen slider next to the mute button",
	tags = {"login", "music", "volume", "audio", "sound", "mute", "title"}
)
public class LoginMusicVolumePlugin extends Plugin
{
	private static final int FALLBACK_LOGGED_IN_TICKS = 100;
	// OSRS's login track FadeInTask runs for 100 client ticks (2.0s at 20ms/tick).
	// Stabilizing in client ticks instead of BeforeRender frames covers the full
	// fade-in regardless of unlocked FPS or startup render stalls.
	static final int TRACK_STABILIZE_CLIENT_TICKS = 120;
	private static final int VOLUME_CHANGE_STABILIZE_TICKS = 5;
	private static final long HOVER_GRACE_NANOS = 600_000_000L;

	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private LoginMusicVolumeConfig config;

	@Inject
	private ConfigManager configManager;

	@Inject
	private MouseManager mouseManager;

	private LoginVolumeOverlayWindow loginOverlayWindow;

	// Read on AWT-EventQueue-0 (MouseManager) and written only on ClientThread
	private volatile boolean loginScreenActive;
	private volatile boolean muteButtonVisible;
	private volatile int cachedCanvasWidth = VolumePillRenderer.FIXED_CANVAS_WIDTH;

	private volatile int currentVolumePercent;
	private volatile boolean loginFlowActive;
	private volatile boolean canvasHoverActive;
	private volatile boolean overlayWindowHovered;
	private volatile long lastHoverNanos;

	private boolean welcomeScreenSeen;
	private int loggedInTicks;
	private int lastMidiTrackCount = -1;
	private MidiRequest lastPrimaryMidiRequest;
	private int lastPrimaryTrackArchiveId = -1;
	private int trackStabilizeTicks;

	// Invoked on AWT-EventQueue-0: never call client.* methods here
	private final MouseAdapter canvasMouseListener = new MouseAdapter()
	{
		@Override
		public MouseEvent mouseMoved(MouseEvent e)
		{
			if (loginScreenActive && muteButtonVisible)
			{
				updateLoginHoverState(e.getX(), e.getY(), cachedCanvasWidth);
			}
			return e;
		}
	};

	// Invoked on AWT-EventQueue-0: never call client.* methods here
	private final MouseWheelListener canvasMouseWheelListener = new MouseWheelListener()
	{
		@Override
		public MouseWheelEvent mouseWheelMoved(MouseWheelEvent e)
		{
			if (!loginScreenActive || !muteButtonVisible || !config.scrollWheelControl() || e.getWheelRotation() == 0)
			{
				return e;
			}

			int width = cachedCanvasWidth;
			Rectangle muteBounds = VolumePillRenderer.getNativeMuteBufferBounds(width);
			Rectangle pillBounds = VolumePillRenderer.getLoginPillBufferBounds(width);
			if (muteBounds.contains(e.getX(), e.getY()) || pillBounds.contains(e.getX(), e.getY()))
			{
				adjustVolumeByWheel(e);
				e.consume();
			}
			return e;
		}
	};

	@Provides
	LoginMusicVolumeConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(LoginMusicVolumeConfig.class);
	}

	@Override
	protected void startUp()
	{
		currentVolumePercent = clampPercent(config.loginVolumePercent());
		loginFlowActive = false;
		loginScreenActive = false;
		muteButtonVisible = false;
		cachedCanvasWidth = VolumePillRenderer.FIXED_CANVAS_WIDTH;
		welcomeScreenSeen = false;
		loggedInTicks = 0;
		lastMidiTrackCount = -1;
		lastPrimaryMidiRequest = null;
		lastPrimaryTrackArchiveId = -1;
		trackStabilizeTicks = 0;
		canvasHoverActive = false;
		overlayWindowHovered = false;
		lastHoverNanos = 0L;

		loginOverlayWindow = new LoginVolumeOverlayWindow(
			this::onUiVolumeInput,
			this::onOverlayWindowHoverChanged
		);

		mouseManager.registerMouseListener(canvasMouseListener);
		mouseManager.registerMouseWheelListener(canvasMouseWheelListener);

		clientThread.invokeLater(() -> handleGameState(client.getGameState()));
	}

	@Override
	protected void shutDown()
	{
		boolean wasLoginFlowActive = loginFlowActive;

		loginFlowActive = false;
		loginScreenActive = false;
		muteButtonVisible = false;
		welcomeScreenSeen = false;
		loggedInTicks = 0;
		lastMidiTrackCount = -1;
		lastPrimaryMidiRequest = null;
		lastPrimaryTrackArchiveId = -1;
		trackStabilizeTicks = 0;
		canvasHoverActive = false;
		overlayWindowHovered = false;

		mouseManager.unregisterMouseListener(canvasMouseListener);
		mouseManager.unregisterMouseWheelListener(canvasMouseWheelListener);

		if (loginOverlayWindow != null)
		{
			loginOverlayWindow.dispose();
			loginOverlayWindow = null;
		}

		if (wasLoginFlowActive)
		{
			clientThread.invokeLater(() ->
			{
				int saved = clampPercent(client.getMusicVolume());
				client.setMusicVolume(saved);
			});
		}
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		handleGameState(event.getGameState());
	}

	@Subscribe
	public void onBeforeRender(BeforeRender event)
	{
		int width = client.getCanvasWidth();
		if (width > 0)
		{
			cachedCanvasWidth = width;
		}

		GameState state = client.getGameState();
		if (isLoginScreenState(state))
		{
			handleLoginScreenFrame();
			return;
		}

		muteButtonVisible = false;
		if (loginOverlayWindow != null)
		{
			loginOverlayWindow.hide();
		}
	}

	@Subscribe
	public void onWidgetLoaded(WidgetLoaded event)
	{
		if (loginFlowActive && event.getGroupId() == InterfaceID.WELCOME_SCREEN)
		{
			welcomeScreenSeen = true;
			if (config.keepVolumeOnWelcomeScreen())
			{
				applyLoginVolume(true);
			}
		}
	}

	@Subscribe
	public void onWidgetClosed(WidgetClosed event)
	{
		if (loginFlowActive && event.getGroupId() == InterfaceID.WELCOME_SCREEN)
		{
			completeLoginAndRestoreVolume("Welcome screen closed");
		}
	}

	@Subscribe
	public void onCanvasSizeChanged(CanvasSizeChanged event)
	{
		int width = client.getCanvasWidth();
		if (width > 0)
		{
			cachedCanvasWidth = width;
		}
		if (loginScreenActive)
		{
			refreshLoginOverlayWindow();
		}
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (!LoginMusicVolumeConfig.GROUP.equals(event.getGroup()))
		{
			return;
		}

		String key = event.getKey();
		clientThread.invokeLater(() ->
		{
			if (LoginMusicVolumeConfig.VOLUME_KEY.equals(key))
			{
				currentVolumePercent = clampPercent(config.loginVolumePercent());
				if (loginFlowActive)
				{
					trackStabilizeTicks = Math.max(trackStabilizeTicks, VOLUME_CHANGE_STABILIZE_TICKS);
					boolean keepAlive = isDraggingOverlay() || client.getGameState() == GameState.LOGGED_IN;
					applyLoginVolume(keepAlive);
				}
			}
			else if (LoginMusicVolumeConfig.KEEP_ON_WELCOME_KEY.equals(key)
				&& !config.keepVolumeOnWelcomeScreen()
				&& loginFlowActive
				&& client.getGameState() == GameState.LOGGED_IN)
			{
				completeLoginAndRestoreVolume("Welcome screen retention disabled");
			}

			if (loginScreenActive)
			{
				refreshLoginOverlayWindow();
			}
		});
	}

	@Subscribe
	public void onClientTick(ClientTick event)
	{
		GameState state = client.getGameState();
		if (isLoginScreenState(state))
		{
			if (!loginFlowActive)
			{
				loginFlowActive = true;
				loginScreenActive = true;
			}
			enforceLoginMusicVolume(false);
			return;
		}

		if (isPreLoginStartupState(state))
		{
			enforcePreLoginStartupMusicVolume(false);
			return;
		}

		if (!loginFlowActive || state != GameState.LOGGED_IN)
		{
			return;
		}

		if (!config.keepVolumeOnWelcomeScreen())
		{
			completeLoginAndRestoreVolume("Welcome screen retention disabled");
			return;
		}

		if (isWelcomeScreenOpen())
		{
			welcomeScreenSeen = true;
			return;
		}

		if (welcomeScreenSeen)
		{
			completeLoginAndRestoreVolume("Welcome screen closed");
			return;
		}

		if (client.getLocalPlayer() != null)
		{
			loggedInTicks++;
			if (loggedInTicks >= FALLBACK_LOGGED_IN_TICKS)
			{
				completeLoginAndRestoreVolume("No welcome screen after timeout");
			}
		}
	}

	@Subscribe
	public void onPostClientTick(PostClientTick event)
	{
		GameState state = client.getGameState();
		if (isLoginScreenState(state))
		{
			if (!loginFlowActive)
			{
				loginFlowActive = true;
				loginScreenActive = true;
			}
			enforceLoginMusicVolume(true);
			return;
		}

		if (isPreLoginStartupState(state))
		{
			enforcePreLoginStartupMusicVolume(true);
		}
	}

	boolean isMuteButtonVisible()
	{
		return muteButtonVisible;
	}

	boolean isLoginFlowActive()
	{
		return loginFlowActive;
	}

	MouseAdapter getCanvasMouseListener()
	{
		return canvasMouseListener;
	}

	MouseWheelListener getCanvasMouseWheelListener()
	{
		return canvasMouseWheelListener;
	}

	void onUiVolumeInput(int percent, boolean dragging)
	{
		int clamped = clampPercent(percent);
		currentVolumePercent = clamped;

		if (!dragging)
		{
			configManager.setConfiguration(
				LoginMusicVolumeConfig.GROUP,
				LoginMusicVolumeConfig.VOLUME_KEY,
				clamped
			);
		}

		clientThread.invokeLater(() ->
		{
			if (loginFlowActive)
			{
				trackStabilizeTicks = Math.max(trackStabilizeTicks, VOLUME_CHANGE_STABILIZE_TICKS);
				boolean keepAlive = dragging || client.getGameState() == GameState.LOGGED_IN;
				applyLoginVolume(keepAlive);
			}
			if (loginScreenActive)
			{
				refreshLoginOverlayWindow();
			}
		});
	}

	void onOverlayWindowHoverChanged(boolean hovered)
	{
		overlayWindowHovered = hovered;
		if (hovered)
		{
			lastHoverNanos = System.nanoTime();
		}
	}

	void handleGameState(GameState state)
	{
		int width = client.getCanvasWidth();
		if (width > 0)
		{
			cachedCanvasWidth = width;
		}

		if (isLoginScreenState(state))
		{
			loginFlowActive = true;
			loginScreenActive = true;
			welcomeScreenSeen = false;
			loggedInTicks = 0;
			lastMidiTrackCount = -1;
			lastPrimaryMidiRequest = null;
			lastPrimaryTrackArchiveId = -1;
			trackStabilizeTicks = TRACK_STABILIZE_CLIENT_TICKS;
			muteButtonVisible = isMuteButtonVisibleInBuffer();

			applyLoginVolume(isDraggingOverlay());
			refreshLoginOverlayWindow();
		}
		else if (state == GameState.LOGGING_IN || state == GameState.LOADING)
		{
			loginScreenActive = false;
			muteButtonVisible = false;
			if (loginOverlayWindow != null)
			{
				loginOverlayWindow.hide();
			}
			if (loginFlowActive)
			{
				applyLoginVolume(true);
			}
		}
		else if (state == GameState.LOGGED_IN)
		{
			loginScreenActive = false;
			muteButtonVisible = false;
			if (loginOverlayWindow != null)
			{
				loginOverlayWindow.hide();
			}

			if (isWelcomeScreenOpen() && config.keepVolumeOnWelcomeScreen())
			{
				loginFlowActive = true;
				welcomeScreenSeen = true;
				loggedInTicks = 0;
				applyLoginVolume(true);
			}
			else if (loginFlowActive)
			{
				if (!config.keepVolumeOnWelcomeScreen())
				{
					completeLoginAndRestoreVolume("Welcome screen retention disabled");
				}
				else
				{
					loggedInTicks = 0;
				}
			}
		}
		else
		{
			loginScreenActive = false;
			muteButtonVisible = false;
			if (loginOverlayWindow != null)
			{
				loginOverlayWindow.hide();
			}
			if (isPreLoginStartupState(state))
			{
				enforcePreLoginStartupMusicVolume(false);
			}
		}
	}

	private void handleLoginScreenFrame()
	{
		if (!loginFlowActive)
		{
			loginFlowActive = true;
			loginScreenActive = true;
		}

		// Primary stabilization runs on ClientTick/PostClientTick so it is not
		// delayed by GPU/UI startup stalls or shortened by unlocked FPS. Still
		// react immediately here if a brand-new track appears before the next tick.
		enforceLoginMusicVolumeOnNewTrackOnly();

		muteButtonVisible = isMuteButtonVisibleInBuffer();

		Point mouse = client.getMouseCanvasPosition();
		if (mouse != null && muteButtonVisible)
		{
			updateLoginHoverState(mouse.getX(), mouse.getY(), cachedCanvasWidth);
		}
		else if (!muteButtonVisible)
		{
			canvasHoverActive = false;
		}

		refreshLoginOverlayWindow();
	}

	private void enforcePreLoginStartupMusicVolume(boolean decrementStabilizeTicks)
	{
		List<MidiRequest> requests = client.getActiveMidiRequests();
		if (requests == null || requests.isEmpty())
		{
			lastMidiTrackCount = 0;
			lastPrimaryMidiRequest = null;
			lastPrimaryTrackArchiveId = -1;
			return;
		}

		loginFlowActive = true;
		enforceLoginMusicVolume(requests, decrementStabilizeTicks);
	}

	private void enforceLoginMusicVolume(boolean decrementStabilizeTicks)
	{
		enforceLoginMusicVolume(client.getActiveMidiRequests(), decrementStabilizeTicks);
	}

	private void enforceLoginMusicVolume(List<MidiRequest> requests, boolean decrementStabilizeTicks)
	{
		int count = requests == null ? 0 : requests.size();
		MidiRequest primaryRequest = count > 0 ? requests.get(0) : null;
		int primaryArchive = primaryRequest != null ? primaryRequest.getArchiveId() : -1;

		if (isNewOrReplacedTrack(count, primaryRequest, primaryArchive))
		{
			trackStabilizeTicks = TRACK_STABILIZE_CLIENT_TICKS;
		}
		lastMidiTrackCount = count;
		lastPrimaryMidiRequest = primaryRequest;
		lastPrimaryTrackArchiveId = primaryArchive;

		if (count > 0 && trackStabilizeTicks > 0)
		{
			applyLoginVolume(isDraggingOverlay());
			if (decrementStabilizeTicks)
			{
				trackStabilizeTicks--;
			}
		}
	}

	private void enforceLoginMusicVolumeOnNewTrackOnly()
	{
		List<MidiRequest> requests = client.getActiveMidiRequests();
		int count = requests == null ? 0 : requests.size();
		MidiRequest primaryRequest = count > 0 ? requests.get(0) : null;
		int primaryArchive = primaryRequest != null ? primaryRequest.getArchiveId() : -1;

		boolean newTrack = isNewOrReplacedTrack(count, primaryRequest, primaryArchive);
		lastMidiTrackCount = count;
		lastPrimaryMidiRequest = primaryRequest;
		lastPrimaryTrackArchiveId = primaryArchive;

		if (newTrack)
		{
			trackStabilizeTicks = TRACK_STABILIZE_CLIENT_TICKS;
			applyLoginVolume(isDraggingOverlay());
		}
	}

	private boolean isNewOrReplacedTrack(int count, MidiRequest primaryRequest, int primaryArchive)
	{
		return count > 0 && (lastMidiTrackCount <= 0
			|| primaryRequest != lastPrimaryMidiRequest
			|| primaryArchive != lastPrimaryTrackArchiveId);
	}

	private void applyLoginVolume(boolean keepTrackAlive)
	{
		int target = clampPercent(currentVolumePercent);
		int applied = (target == 0 && keepTrackAlive) ? 1 : target;

		List<MidiRequest> requests = client.getActiveMidiRequests();
		if (applied == 0 && (requests == null || requests.isEmpty()))
		{
			return;
		}

		client.setMusicVolume(applied);
	}

	private void completeLoginAndRestoreVolume(String reason)
	{
		if (!loginFlowActive)
		{
			return;
		}

		loginFlowActive = false;
		loginScreenActive = false;
		muteButtonVisible = false;
		welcomeScreenSeen = false;
		loggedInTicks = 0;
		lastMidiTrackCount = -1;
		lastPrimaryMidiRequest = null;
		lastPrimaryTrackArchiveId = -1;
		trackStabilizeTicks = 0;

		int savedVolume = clampPercent(client.getMusicVolume());
		client.setMusicVolume(savedVolume);
		log.debug("Restored in-game music volume to {}% ({})", savedVolume, reason);
	}

	private boolean isWelcomeScreenOpen()
	{
		Widget welcomeWidget = client.getWidget(InterfaceID.WelcomeScreen.UNIVERSE);
		return welcomeWidget != null && !welcomeWidget.isHidden();
	}

	private void refreshLoginOverlayWindow()
	{
		if (loginOverlayWindow == null)
		{
			return;
		}

		OverlayDisplayMode mode = config.overlayDisplayMode();
		if (mode == OverlayDisplayMode.HIDDEN || !loginScreenActive || !muteButtonVisible)
		{
			loginOverlayWindow.hide();
			return;
		}

		boolean shouldShow = mode == OverlayDisplayMode.ALWAYS || isLoginOverlayHoverVisible();
		if (!shouldShow)
		{
			loginOverlayWindow.hide();
			return;
		}

		Canvas canvas = client.getCanvas();
		int canvasWidth = cachedCanvasWidth;
		Rectangle bufferBounds = VolumePillRenderer.getLoginPillBufferBounds(canvasWidth);

		double scaleX = 1.0;
		double scaleY = 1.0;
		boolean fastStretch = false;
		if (client.isStretchedEnabled())
		{
			fastStretch = client.isStretchedFast();
			Dimension real = client.getRealDimensions();
			Dimension stretched = client.getStretchedDimensions();
			if (real != null && stretched != null
				&& real.getWidth() > 0 && real.getHeight() > 0
				&& stretched.getWidth() > 0 && stretched.getHeight() > 0)
			{
				scaleX = stretched.getWidth() / real.getWidth();
				scaleY = stretched.getHeight() / real.getHeight();
			}
		}

		List<MidiRequest> requests = client.getActiveMidiRequests();
		boolean trackStopped = requests == null || requests.isEmpty();

		loginOverlayWindow.update(
			canvas,
			true,
			currentVolumePercent,
			trackStopped,
			config.scrollWheelControl(),
			fastStretch,
			bufferBounds,
			scaleX,
			scaleY
		);
	}

	private boolean isLoginOverlayHoverVisible()
	{
		if (canvasHoverActive || overlayWindowHovered || isDraggingOverlay())
		{
			return true;
		}
		return lastHoverNanos > 0L && (System.nanoTime() - lastHoverNanos) < HOVER_GRACE_NANOS;
	}

	private void updateLoginHoverState(int bufferX, int bufferY, int canvasWidth)
	{
		Rectangle muteBounds = VolumePillRenderer.getNativeMuteBufferBounds(canvasWidth);
		Rectangle pillBounds = VolumePillRenderer.getLoginPillBufferBounds(canvasWidth);
		boolean over = muteBounds.contains(bufferX, bufferY) || pillBounds.contains(bufferX, bufferY);
		canvasHoverActive = over;
		if (over)
		{
			lastHoverNanos = System.nanoTime();
		}
	}

	/**
	 * Checks the stone bevel pixels of OSRS's native titlemute sprite at (muteX, 463)
	 * so the overlay hides automatically while the login world switcher or black
	 * pre-load frame is displayed.
	 */
	private boolean isMuteButtonVisibleInBuffer()
	{
		BufferProvider bp = client.getBufferProvider();
		if (bp == null)
		{
			return false;
		}

		int[] pixels = bp.getPixels();
		int width = bp.getWidth();
		int height = bp.getHeight();
		if (pixels == null || width <= 0 || height < 500 || pixels.length < width * height)
		{
			return false;
		}

		int muteX = VolumePillRenderer.getLoginXPadding(width) + VolumePillRenderer.MUTE_BUTTON_X_OFFSET;
		int startX = Math.max(0, muteX + 10);
		int endX = Math.min(width - 1, muteX + 26);

		for (int y = 493; y <= 496; y++)
		{
			int rowOffset = y * width;
			for (int x = startX; x <= endX; x++)
			{
				if ((pixels[rowOffset + x] & 0x00FFFFFF) != 0)
				{
					return true;
				}
			}
		}
		return false;
	}

	private void adjustVolumeByWheel(MouseWheelEvent e)
	{
		int step = e.isShiftDown() ? 1 : 5;
		int delta = e.getWheelRotation() < 0 ? step : -step;
		int next = clampPercent(currentVolumePercent + delta);
		onUiVolumeInput(next, false);
	}

	private boolean isDraggingOverlay()
	{
		return loginOverlayWindow != null && loginOverlayWindow.isDragging();
	}

	private static boolean isLoginScreenState(GameState state)
	{
		return state == GameState.LOGIN_SCREEN || state == GameState.LOGIN_SCREEN_AUTHENTICATOR;
	}

	private static boolean isPreLoginStartupState(GameState state)
	{
		return state == GameState.STARTING || state == GameState.UNKNOWN;
	}

	static int clampPercent(int value)
	{
		return Math.max(0, Math.min(100, value));
	}
}
