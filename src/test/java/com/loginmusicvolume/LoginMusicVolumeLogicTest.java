package com.loginmusicvolume;

import java.awt.Canvas;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.util.Collections;
import net.runelite.api.BufferProvider;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.MidiRequest;
import net.runelite.api.events.BeforeRender;
import net.runelite.api.events.ClientTick;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.WidgetClosed;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.input.MouseManager;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@RunWith(MockitoJUnitRunner.class)
public class LoginMusicVolumeLogicTest
{
	@Mock
	private Client client;

	@Mock
	private ClientThread clientThread;

	@Mock
	private LoginMusicVolumeConfig config;

	@Mock
	private ConfigManager configManager;

	@Mock
	private MouseManager mouseManager;

	@InjectMocks
	private LoginMusicVolumePlugin plugin;

	@Before
	public void setUp()
	{
		when(config.loginVolumePercent()).thenReturn(20);
		when(config.overlayDisplayMode()).thenReturn(OverlayDisplayMode.HIDDEN);
		when(config.keepVolumeOnWelcomeScreen()).thenReturn(true);

		when(client.getGameState()).thenReturn(GameState.STARTING);
		when(client.getMusicVolume()).thenReturn(50);

		MidiRequest activeTrack = mock(MidiRequest.class);
		when(client.getActiveMidiRequests()).thenReturn(Collections.singletonList(activeTrack));

		doAnswer(invocation ->
		{
			Runnable task = invocation.getArgument(0);
			task.run();
			return null;
		}).when(clientThread).invokeLater(any(Runnable.class));
	}

	@After
	public void tearDown()
	{
		plugin.shutDown();
	}

	@Test
	public void testLoginScreenAppliesConfiguredPercentDirectly()
	{
		plugin.startUp();
		reset(client);

		MidiRequest activeTrack = mock(MidiRequest.class);
		when(client.getActiveMidiRequests()).thenReturn(Collections.singletonList(activeTrack));

		GameStateChanged event = new GameStateChanged();
		event.setGameState(GameState.LOGIN_SCREEN);
		plugin.onGameStateChanged(event);

		verify(client).setMusicVolume(20);
	}

	@Test
	public void testDraggingAtZeroUsesOneToKeepTrackAliveWhileReleaseUsesZero()
	{
		plugin.startUp();
		when(client.getGameState()).thenReturn(GameState.LOGIN_SCREEN);
		GameStateChanged event = new GameStateChanged();
		event.setGameState(GameState.LOGIN_SCREEN);
		plugin.onGameStateChanged(event);

		reset(client);
		MidiRequest activeTrack = mock(MidiRequest.class);
		when(client.getGameState()).thenReturn(GameState.LOGIN_SCREEN);
		when(client.getActiveMidiRequests()).thenReturn(Collections.singletonList(activeTrack));

		plugin.onUiVolumeInput(0, true);
		verify(client).setMusicVolume(1);
		verify(configManager, never()).setConfiguration(
			LoginMusicVolumeConfig.GROUP,
			LoginMusicVolumeConfig.VOLUME_KEY,
			0
		);

		plugin.onUiVolumeInput(0, false);
		verify(client).setMusicVolume(0);
		verify(configManager).setConfiguration(
			LoginMusicVolumeConfig.GROUP,
			LoginMusicVolumeConfig.VOLUME_KEY,
			0
		);
	}

	@Test
	public void testUnmutingNativeMuteButtonReappliesLoginVolumeOnBeforeRender()
	{
		plugin.startUp();
		when(client.getGameState()).thenReturn(GameState.LOGIN_SCREEN);
		when(client.getActiveMidiRequests()).thenReturn(Collections.emptyList());

		GameStateChanged event = new GameStateChanged();
		event.setGameState(GameState.LOGIN_SCREEN);
		plugin.onGameStateChanged(event);

		plugin.onBeforeRender(new BeforeRender());
		clearInvocations(client);

		MidiRequest unmutedTrack = mock(MidiRequest.class);
		when(unmutedTrack.getArchiveId()).thenReturn(62);
		when(client.getGameState()).thenReturn(GameState.LOGIN_SCREEN);
		when(client.getActiveMidiRequests()).thenReturn(Collections.singletonList(unmutedTrack));

		plugin.onBeforeRender(new BeforeRender());
		verify(client).setMusicVolume(20);
	}

	@Test
	public void testBeforeRenderTracksWorldSelectMuteButtonVisibilityWithoutResizing()
	{
		plugin.startUp();

		int width = VolumePillRenderer.FIXED_CANVAS_WIDTH;
		int height = 503;
		int[] pixels = new int[width * height];
		BufferProvider bp = mock(BufferProvider.class);
		when(bp.getWidth()).thenReturn(width);
		when(bp.getHeight()).thenReturn(height);
		when(bp.getPixels()).thenReturn(pixels);

		when(client.getCanvasWidth()).thenReturn(width);
		when(client.getBufferProvider()).thenReturn(bp);
		when(client.getGameState()).thenReturn(GameState.LOGIN_SCREEN);

		GameStateChanged loginEvent = new GameStateChanged();
		loginEvent.setGameState(GameState.LOGIN_SCREEN);
		plugin.onGameStateChanged(loginEvent);

		// Login screen draws stone bevel pixels under titlemute at y=494
		int muteProbeX = VolumePillRenderer.getLoginXPadding(width) + VolumePillRenderer.MUTE_BUTTON_X_OFFSET + 15;
		pixels[494 * width + muteProbeX] = 0xFF4C4E54;
		plugin.onBeforeRender(new BeforeRender());
		assertTrue(plugin.isMuteButtonVisible());

		// World select clears buffer to black (0) -> next BeforeRender hides immediately
		pixels[494 * width + muteProbeX] = 0;
		plugin.onBeforeRender(new BeforeRender());
		assertFalse(plugin.isMuteButtonVisible());

		// Returning to login menu redraws titlemute -> next BeforeRender shows immediately
		pixels[494 * width + muteProbeX] = 0xFF4C4E54;
		plugin.onBeforeRender(new BeforeRender());
		assertTrue(plugin.isMuteButtonVisible());
	}

	@Test
	public void testEdtMouseListenersNeverCallClientWidgetOrCanvasMethods()
	{
		plugin.startUp();
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);

		GameStateChanged loggedInEvent = new GameStateChanged();
		loggedInEvent.setGameState(GameState.LOGGED_IN);
		plugin.onGameStateChanged(loggedInEvent);
		reset(client);

		Canvas dummyCanvas = new Canvas();
		MouseEvent moveEvent = new MouseEvent(dummyCanvas, MouseEvent.MOUSE_MOVED, 0L, 0, 380, 280, 0, false);
		MouseWheelEvent wheelEvent = new MouseWheelEvent(
			dummyCanvas,
			MouseEvent.MOUSE_WHEEL,
			0L,
			0,
			730,
			475,
			0,
			false,
			MouseWheelEvent.WHEEL_UNIT_SCROLL,
			1,
			-1
		);

		plugin.getCanvasMouseListener().mouseMoved(moveEvent);
		plugin.getCanvasMouseWheelListener().mouseWheelMoved(wheelEvent);

		verify(client, never()).getWidget(InterfaceID.WelcomeScreen.UNIVERSE);
		verify(client, never()).getCanvasWidth();
	}

	@Test
	public void testClosingWelcomeScreenRestoresSavedInGameVolumeWithoutOverlay()
	{
		plugin.startUp();
		when(client.getGameState()).thenReturn(GameState.LOGIN_SCREEN);
		GameStateChanged loginEvent = new GameStateChanged();
		loginEvent.setGameState(GameState.LOGIN_SCREEN);
		plugin.onGameStateChanged(loginEvent);

		Widget welcomeWidget = mock(Widget.class);
		when(welcomeWidget.isHidden()).thenReturn(false);
		when(client.getWidget(InterfaceID.WelcomeScreen.UNIVERSE)).thenReturn(welcomeWidget);
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(client.getMusicVolume()).thenReturn(50);

		GameStateChanged loggedInEvent = new GameStateChanged();
		loggedInEvent.setGameState(GameState.LOGGED_IN);
		plugin.onGameStateChanged(loggedInEvent);

		assertTrue(plugin.isLoginFlowActive());
		verify(client, never()).setMusicVolume(50);

		// ClientTick sees welcome screen still open, then closed
		plugin.onClientTick(new ClientTick());
		verify(client, never()).setMusicVolume(50);

		plugin.onWidgetClosed(new WidgetClosed(InterfaceID.WELCOME_SCREEN, 0, true));

		assertFalse(plugin.isLoginFlowActive());
		verify(client).setMusicVolume(50);
	}

	@Test
	public void testDisabledWelcomeRetentionRestoresImmediatelyOnLoggedIn()
	{
		when(config.keepVolumeOnWelcomeScreen()).thenReturn(false);

		plugin.startUp();
		when(client.getGameState()).thenReturn(GameState.LOGIN_SCREEN);
		GameStateChanged loginEvent = new GameStateChanged();
		loginEvent.setGameState(GameState.LOGIN_SCREEN);
		plugin.onGameStateChanged(loginEvent);

		reset(client);
		when(client.getMusicVolume()).thenReturn(65);

		GameStateChanged loggedInEvent = new GameStateChanged();
		loggedInEvent.setGameState(GameState.LOGGED_IN);
		plugin.onGameStateChanged(loggedInEvent);

		verify(client).setMusicVolume(65);
		assertFalse(plugin.isLoginFlowActive());
	}
}
