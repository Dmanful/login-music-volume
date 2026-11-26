package com.loginmusicvolume;

import com.google.inject.Provides;
import java.awt.Canvas;
import java.awt.Dimension;
import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.util.List;
import javax.inject.Inject;
import javax.swing.SwingUtilities;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.BufferProvider;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.MidiRequest;
import net.runelite.api.Point;
import net.runelite.api.events.CanvasSizeChanged;
import net.runelite.api.events.ClientTick;
import net.runelite.api.events.GameStateChanged;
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
import net.runelite.client.ui.overlay.OverlayManager;

@Slf4j
@PluginDescriptor(
	name = "Login Music Volume",
	description = "Adjusts login screen music volume with an on-screen slider next to the mute button",
	tags = {"login", "music", "volume", "audio", "sound", "mute"}
)
public class LoginMusicVolumePlugin extends Plugin
{
	private static final int FALLBACK_LOGGED_IN_TICKS = 100;
	private static final int TRACK_STABILIZE_TICKS = 20;
	private static final long HOVER_GRACE_NANOS = 600_000_000L;

	private static final String LEGACY_PENDING_KEY = "internalOverridePending";
	private static final String LEGACY_RESTORE_KEY = "internalRestoreVolume";
	private static final String LEGACY_SVCL_KEY = "svclPath";

	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private LoginMusicVolumeConfig config;

	@Inject
	private ConfigManager configManager;

	@Inject
	private OverlayManager overlayManager;

	@Inject
	private MouseManager mouseManager;

	@Inject
	private WelcomeScreenVolumeOverlay welcomeScreenOverlay;

	private LoginVolumeOverlayWindow loginOverlayWindow;

	private volatile int currentVolumePercent;
	private volatile boolean loginFlowActive;
	private volatile boolean loginScreenActive;
	private volatile boolean welcomeOverlayHovered;
	private volatile boolean welcomeOverlayDragging;
	private volatile boolean canvasHoverActive;
	private volatile boolean overlayWindowHovered;
	private volatile long lastHoverNanos;

	private boolean welcomeScreenSeen;
	private int loggedInTicks;
	private int lastMidiTrackCount = -1;
	private int lastPrimaryTrackArchiveId = -1;
	private int trackStabilizeTicks;

	private final MouseAdapter canvasMouseListener = new MouseAdapter()
	{
		@Override
		public MouseEvent mouseMoved(MouseEvent e)
		{
			if (loginScreenActive)
			{
				updateLoginHoverState(e.getX(), e.getY());
			}
			else if (isWelcomeOverlayVisible() && !welcomeOverlayDragging)
			{
				Rectangle bounds = getWelcomeBounds();
				welcomeOverlayHovered = bounds.contains(e.getX(), e.getY());
			}
			return e;
		}

		@Override
		public MouseEvent mousePressed(MouseEvent e)
		{
			if (!isWelcomeOverlayVisible() || !SwingUtilities.isLeftMouseButton(e))
			{
				return e;
			}

			Rectangle bounds = getWelcomeBounds();
			if (bounds.contains(e.getX(), e.getY()))
			{
				welcomeOverlayDragging = true;
				welcomeOverlayHovered = true;
				int next = VolumePillRenderer.percentFromLocalX(e.getX() - bounds.x, bounds.width);
				onUiVolumeInput(next, true);
				e.consume();
			}
			return e;
		}

		@Override
		public MouseEvent mouseDragged(MouseEvent e)
		{
			if (!welcomeOverlayDragging)
			{
				return e;
			}

			Rectangle bounds = getWelcomeBounds();
			int next = VolumePillRenderer.percentFromLocalX(e.getX() - bounds.x, bounds.width);
			onUiVolumeInput(next, true);
			e.consume();
			return e;
		}

		@Override
		public MouseEvent mouseReleased(MouseEvent e)
		{
			if (!welcomeOverlayDragging || !SwingUtilities.isLeftMouseButton(e))
			{
				return e;
			}

			welcomeOverlayDragging = false;
			Rectangle bounds = getWelcomeBounds();
			int next = VolumePillRenderer.percentFromLocalX(e.getX() - bounds.x, bounds.width);
			onUiVolumeInput(next, false);
			e.consume();
			return e;
		}
	};

	private final MouseWheelListener canvasMouseWheelListener = new MouseWheelListener()
	{
		@Override
		public MouseWheelEvent mouseWheelMoved(MouseWheelEvent e)
		{
			if (!config.scrollWheelControl() || e.getWheelRotation() == 0)
			{
				return e;
			}

			if (loginScreenActive)
			{
				int canvasWidth = client.getCanvasWidth();
				Rectangle muteBounds = VolumePillRenderer.getNativeMuteBufferBounds(canvasWidth);
				Rectangle pillBounds = VolumePillRenderer.getLoginPillBufferBounds(canvasWidth);
				if (muteBounds.contains(e.getX(), e.getY()) || pillBounds.contains(e.getX(), e.getY()))
				{
					adjustVolumeByWheel(e);
					e.consume();
				}
			}
			else if (isWelcomeOverlayVisible())
			{
				Rectangle bounds = getWelcomeBounds();
				if (bounds.contains(e.getX(), e.getY()))
				{
					adjustVolumeByWheel(e);
					e.consume();
				}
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
		cleanLegacyConfigKeys();

		currentVolumePercent = clampPercent(config.loginVolumePercent());
		loginFlowActive = false;
		loginScreenActive = false;
		welcomeScreenSeen = false;
		loggedInTicks = 0;
		lastMidiTrackCount = -1;
		lastPrimaryTrackArchiveId = -1;
		trackStabilizeTicks = 0;
		welcomeOverlayHovered = false;
		welcomeOverlayDragging = false;
		canvasHoverActive = false;
		overlayWindowHovered = false;
		lastHoverNanos = 0L;

		loginOverlayWindow = new LoginVolumeOverlayWindow(
			this::onUiVolumeInput,
			this::onOverlayWindowHoverChanged
		);

		overlayManager.add(welcomeScreenOverlay);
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
		welcomeScreenSeen = false;
		loggedInTicks = 0;
		welcomeOverlayHovered = false;
		welcomeOverlayDragging = false;
		canvasHoverActive = false;
		overlayWindowHovered = false;

		mouseManager.unregisterMouseListener(canvasMouseListener);
		mouseManager.unregisterMouseWheelListener(canvasMouseWheelListener);
		overlayManager.remove(welcomeScreenOverlay);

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
					boolean keepAlive = isDraggingAnyOverlay() || client.getGameState() == GameState.LOGGED_IN;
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
			handleLoginScreenTick();
			return;
		}

		if (loginOverlayWindow != null)
		{
			loginOverlayWindow.hide();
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

	int getCurrentVolumePercent()
	{
		return currentVolumePercent;
	}

	boolean isWelcomeOverlayHovered()
	{
		return welcomeOverlayHovered;
	}

	boolean isWelcomeOverlayDragging()
	{
		return welcomeOverlayDragging;
	}

	boolean isWelcomeOverlayVisible()
	{
		return loginFlowActive
			&& config.keepVolumeOnWelcomeScreen()
			&& config.showWelcomeOverlay()
			&& client.getGameState() == GameState.LOGGED_IN
			&& isWelcomeScreenOpen();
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
		if (isLoginScreenState(state))
		{
			loginFlowActive = true;
			loginScreenActive = true;
			welcomeScreenSeen = false;
			loggedInTicks = 0;
			welcomeOverlayHovered = false;
			welcomeOverlayDragging = false;
			lastMidiTrackCount = -1;
			lastPrimaryTrackArchiveId = -1;
			trackStabilizeTicks = TRACK_STABILIZE_TICKS;

			applyLoginVolume(isDraggingAnyOverlay());
			refreshLoginOverlayWindow();
		}
		else if (state == GameState.LOGGING_IN || state == GameState.LOADING)
		{
			loginScreenActive = false;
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
			if (loginOverlayWindow != null)
			{
				loginOverlayWindow.hide();
			}
		}
	}

	private void handleLoginScreenTick()
	{
		if (!loginFlowActive)
		{
			loginFlowActive = true;
			loginScreenActive = true;
		}

		List<MidiRequest> requests = client.getActiveMidiRequests();
		int count = requests == null ? 0 : requests.size();
		int primaryArchive = (count > 0 && requests.get(0) != null) ? requests.get(0).getArchiveId() : -1;

		if (count > 0 && (lastMidiTrackCount <= 0 || primaryArchive != lastPrimaryTrackArchiveId))
		{
			trackStabilizeTicks = TRACK_STABILIZE_TICKS;
		}
		lastMidiTrackCount = count;
		lastPrimaryTrackArchiveId = primaryArchive;

		if (count > 0 && trackStabilizeTicks > 0)
		{
			trackStabilizeTicks--;
			applyLoginVolume(isDraggingAnyOverlay());
		}

		Point mouse = client.getMouseCanvasPosition();
		if (mouse != null)
		{
			updateLoginHoverState(mouse.getX(), mouse.getY());
		}

		refreshLoginOverlayWindow();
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
		welcomeScreenSeen = false;
		loggedInTicks = 0;
		lastMidiTrackCount = -1;
		lastPrimaryTrackArchiveId = -1;
		trackStabilizeTicks = 0;
		welcomeOverlayHovered = false;
		welcomeOverlayDragging = false;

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
		if (mode == OverlayDisplayMode.HIDDEN || !loginScreenActive || !isMuteButtonVisibleInBuffer())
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
		int canvasWidth = client.getCanvasWidth();
		Rectangle bufferBounds = VolumePillRenderer.getLoginPillBufferBounds(canvasWidth);

		double scaleX = 1.0;
		double scaleY = 1.0;
		if (client.isStretchedEnabled())
		{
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
			bufferBounds,
			scaleX,
			scaleY
		);
	}

	private boolean isLoginOverlayHoverVisible()
	{
		if (canvasHoverActive || overlayWindowHovered || isDraggingAnyOverlay())
		{
			return true;
		}
		return lastHoverNanos > 0L && (System.nanoTime() - lastHoverNanos) < HOVER_GRACE_NANOS;
	}

	private void updateLoginHoverState(int bufferX, int bufferY)
	{
		int canvasWidth = client.getCanvasWidth();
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

	private Rectangle getWelcomeBounds()
	{
		return VolumePillRenderer.getWelcomePillBounds(
			client.getCanvasWidth(),
			client.getCanvasHeight()
		);
	}

	private boolean isDraggingAnyOverlay()
	{
		return welcomeOverlayDragging || (loginOverlayWindow != null && loginOverlayWindow.isDragging());
	}

	private void cleanLegacyConfigKeys()
	{
		configManager.unsetConfiguration(LoginMusicVolumeConfig.GROUP, LEGACY_PENDING_KEY);
		configManager.unsetConfiguration(LoginMusicVolumeConfig.GROUP, LEGACY_RESTORE_KEY);
		configManager.unsetConfiguration(LoginMusicVolumeConfig.GROUP, LEGACY_SVCL_KEY);
	}

	private static boolean isLoginScreenState(GameState state)
	{
		return state == GameState.LOGIN_SCREEN || state == GameState.LOGIN_SCREEN_AUTHENTICATOR;
	}

	static int clampPercent(int value)
	{
		return Math.max(0, Math.min(100, value));
	}
}
