package com.loginmusicvolume;

import java.awt.BorderLayout;
import java.awt.Canvas;
import java.awt.Dimension;
import java.awt.Frame;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.event.WindowEvent;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.JFrame;
import javax.swing.JWindow;
import javax.swing.SwingUtilities;
import org.junit.Assume;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class LoginVolumeOverlayWindowTest
{
	@Test
	public void testInactiveOwnerPolicyHidesOnlyOnMacOs()
	{
		// macOS: hide when neither owner nor overlay window is active
		assertTrue(LoginVolumeOverlayWindow.shouldHideForInactiveOwner(true, false, false));
		assertFalse(LoginVolumeOverlayWindow.shouldHideForInactiveOwner(true, true, false));
		assertFalse(LoginVolumeOverlayWindow.shouldHideForInactiveOwner(true, false, true));

		// Windows/Linux: stay visible on multi-monitor setups even when owner is unfocused
		assertFalse(LoginVolumeOverlayWindow.shouldHideForInactiveOwner(false, false, false));
		assertFalse(LoginVolumeOverlayWindow.shouldHideForInactiveOwner(false, true, false));

		// Deactivation event policy: hide on macOS unless focus moved to the overlay itself
		Window overlayWindow = org.mockito.Mockito.mock(Window.class);
		Window otherWindow = org.mockito.Mockito.mock(Window.class);
		assertTrue(LoginVolumeOverlayWindow.shouldHideOnDeactivate(true, null, overlayWindow));
		assertTrue(LoginVolumeOverlayWindow.shouldHideOnDeactivate(true, otherWindow, overlayWindow));
		assertFalse(LoginVolumeOverlayWindow.shouldHideOnDeactivate(true, overlayWindow, overlayWindow));
		assertFalse(LoginVolumeOverlayWindow.shouldHideOnDeactivate(false, null, overlayWindow));
		assertFalse(LoginVolumeOverlayWindow.shouldHideOnDeactivate(false, otherWindow, overlayWindow));
	}

	@Test
	public void testConfigureWindowForMacUsesPopupAndHidesOnDeactivate() throws Exception
	{
		Assume.assumeFalse("Requires non-headless AWT environment", GraphicsEnvironment.isHeadless());

		SwingUtilities.invokeAndWait(() ->
		{
			JWindow macWindow = new JWindow();
			try
			{
				LoginVolumeOverlayWindow.configureWindowForPlatform(macWindow, true);
				assertEquals(Window.Type.POPUP, macWindow.getType());
				assertEquals(
					Boolean.TRUE,
					macWindow.getRootPane().getClientProperty(LoginVolumeOverlayWindow.MAC_HIDES_ON_DEACTIVATE_PROPERTY)
				);
				assertEquals(
					Boolean.FALSE,
					macWindow.getRootPane().getClientProperty(LoginVolumeOverlayWindow.MAC_WINDOW_SHADOW_PROPERTY)
				);
			}
			finally
			{
				macWindow.dispose();
			}

			JWindow winWindow = new JWindow();
			try
			{
				LoginVolumeOverlayWindow.configureWindowForPlatform(winWindow, false);
				assertEquals(Window.Type.NORMAL, winWindow.getType());
				assertNull(
					winWindow.getRootPane().getClientProperty(LoginVolumeOverlayWindow.MAC_HIDES_ON_DEACTIVATE_PROPERTY)
				);
				assertNull(
					winWindow.getRootPane().getClientProperty(LoginVolumeOverlayWindow.MAC_WINDOW_SHADOW_PROPERTY)
				);
			}
			finally
			{
				winWindow.dispose();
			}
		});
	}

	@Test
	public void testResizeHidesOverlayUntilSettleTimerCompletes() throws Exception
	{
		Assume.assumeFalse("Requires non-headless AWT environment", GraphicsEnvironment.isHeadless());

		JFrame[] frameHolder = new JFrame[1];
		Canvas[] canvasHolder = new Canvas[1];
		LoginVolumeOverlayWindow overlay = new LoginVolumeOverlayWindow(
			(vol, dragging) -> {},
			hovered -> {},
			false,
			80,
			100
		);

		try
		{
			SwingUtilities.invokeAndWait(() ->
			{
				JFrame frame = new JFrame("Overlay Resize Test");
				frame.setLayout(new BorderLayout());
				Canvas canvas = new Canvas();
				canvas.setPreferredSize(new Dimension(765, 503));
				frame.add(canvas, BorderLayout.CENTER);
				frame.pack();
				frame.setLocation(-2000, -2000);
				frame.setVisible(true);
				frameHolder[0] = frame;
				canvasHolder[0] = canvas;
			});

			Rectangle bounds = VolumePillRenderer.getLoginPillBufferBounds(765);
			overlay.update(canvasHolder[0], true, 25, false, true, false, bounds, 1.0, 1.0);
			flushEdt();

			AtomicBoolean visibleBeforeResize = new AtomicBoolean();
			SwingUtilities.invokeAndWait(() ->
			{
				JWindow w = overlay.getWindowForTest();
				assertNotNull(w);
				visibleBeforeResize.set(w.isVisible());
			});
			assertTrue("Overlay should be visible before resize", visibleBeforeResize.get());

			// Trigger an actual owner resize
			SwingUtilities.invokeAndWait(() ->
			{
				Dimension sz = frameHolder[0].getSize();
				frameHolder[0].setSize(sz.width + 60, sz.height + 40);
				frameHolder[0].validate();
			});
			flushEdt();

			AtomicBoolean settlingAfterResize = new AtomicBoolean();
			AtomicBoolean visibleDuringResize = new AtomicBoolean();
			SwingUtilities.invokeAndWait(() ->
			{
				settlingAfterResize.set(overlay.isSettlingResizeForTest());
				visibleDuringResize.set(overlay.getWindowForTest().isVisible());
			});
			assertTrue("Overlay should enter resize-settle state", settlingAfterResize.get());
			assertFalse("Overlay should hide cleanly during active resize", visibleDuringResize.get());

			// Wait for settle timer to fire and restore visibility
			Thread.sleep(200L);
			flushEdt();

			AtomicBoolean settlingAfterWait = new AtomicBoolean();
			AtomicBoolean visibleAfterSettle = new AtomicBoolean();
			SwingUtilities.invokeAndWait(() ->
			{
				settlingAfterWait.set(overlay.isSettlingResizeForTest());
				visibleAfterSettle.set(overlay.getWindowForTest().isVisible());
			});
			assertFalse("Resize-settle state should clear after timer fires", settlingAfterWait.get());
			assertTrue("Overlay should reappear once resize settles", visibleAfterSettle.get());
		}
		finally
		{
			overlay.dispose();
			flushEdt();
			if (frameHolder[0] != null)
			{
				SwingUtilities.invokeAndWait(() -> frameHolder[0].dispose());
			}
		}
	}

	@Test
	public void testMoveHidesOverlayUntilSettleTimerCompletes() throws Exception
	{
		Assume.assumeFalse("Requires non-headless AWT environment", GraphicsEnvironment.isHeadless());

		JFrame[] frameHolder = new JFrame[1];
		Canvas[] canvasHolder = new Canvas[1];
		LoginVolumeOverlayWindow overlay = new LoginVolumeOverlayWindow(
			(vol, dragging) -> {},
			hovered -> {},
			false,
			80,
			100
		);

		try
		{
			SwingUtilities.invokeAndWait(() ->
			{
				JFrame frame = new JFrame("Overlay Move Test");
				frame.setLayout(new BorderLayout());
				Canvas canvas = new Canvas();
				canvas.setPreferredSize(new Dimension(765, 503));
				frame.add(canvas, BorderLayout.CENTER);
				frame.pack();
				frame.setLocation(40, 60);
				frame.setVisible(true);
				frameHolder[0] = frame;
				canvasHolder[0] = canvas;
			});
			Thread.sleep(50L);
			flushEdt();

			Rectangle bounds = VolumePillRenderer.getLoginPillBufferBounds(765);
			overlay.update(canvasHolder[0], true, 25, false, true, false, bounds, 1.0, 1.0);
			flushEdt();

			SwingUtilities.invokeAndWait(() ->
			{
				java.awt.Point loc = frameHolder[0].getLocation();
				frameHolder[0].setLocation(loc.x + 40, loc.y + 30);
				frameHolder[0].dispatchEvent(
					new java.awt.event.ComponentEvent(frameHolder[0], java.awt.event.ComponentEvent.COMPONENT_MOVED)
				);
			});
			flushEdt();

			AtomicBoolean hiddenDuringMove = new AtomicBoolean();
			SwingUtilities.invokeAndWait(() ->
				hiddenDuringMove.set(overlay.isSettlingResizeForTest() && !overlay.getWindowForTest().isVisible())
			);
			assertTrue("Overlay should hide cleanly while owner window is moving", hiddenDuringMove.get());

			Thread.sleep(200L);
			flushEdt();

			AtomicBoolean visibleAfterMove = new AtomicBoolean();
			SwingUtilities.invokeAndWait(() ->
				visibleAfterMove.set(!overlay.isSettlingResizeForTest() && overlay.getWindowForTest().isVisible())
			);
			assertTrue("Overlay should reappear once move settles", visibleAfterMove.get());
		}
		finally
		{
			overlay.dispose();
			flushEdt();
			if (frameHolder[0] != null)
			{
				SwingUtilities.invokeAndWait(() -> frameHolder[0].dispose());
			}
		}
	}

	@Test
	public void testWindowStateTransitionReattachesOverlayAfterSettle() throws Exception
	{
		Assume.assumeFalse("Requires non-headless AWT environment", GraphicsEnvironment.isHeadless());

		JFrame[] frameHolder = new JFrame[1];
		Canvas[] canvasHolder = new Canvas[1];
		LoginVolumeOverlayWindow overlay = new LoginVolumeOverlayWindow(
			(vol, dragging) -> {},
			hovered -> {},
			false,
			60,
			80
		);

		try
		{
			SwingUtilities.invokeAndWait(() ->
			{
				JFrame frame = new JFrame("Overlay State Transition Test");
				frame.setLayout(new BorderLayout());
				Canvas canvas = new Canvas();
				canvas.setPreferredSize(new Dimension(765, 503));
				frame.add(canvas, BorderLayout.CENTER);
				frame.pack();
				frame.setLocation(-2000, -2000);
				frame.setVisible(true);
				frameHolder[0] = frame;
				canvasHolder[0] = canvas;
			});

			Rectangle bounds = VolumePillRenderer.getLoginPillBufferBounds(765);
			overlay.update(canvasHolder[0], true, 30, false, true, false, bounds, 1.0, 1.0);
			flushEdt();

			// Simulate OSXFullScreenAdapter / maximize state transition
			SwingUtilities.invokeAndWait(() ->
			{
				WindowEvent enterFsState = new WindowEvent(
					frameHolder[0],
					WindowEvent.WINDOW_STATE_CHANGED,
					Frame.NORMAL,
					Frame.MAXIMIZED_BOTH
				);
				frameHolder[0].dispatchEvent(enterFsState);
			});
			flushEdt();

			AtomicBoolean hiddenDuringTransition = new AtomicBoolean();
			SwingUtilities.invokeAndWait(() ->
				hiddenDuringTransition.set(!overlay.getWindowForTest().isVisible())
			);
			assertTrue("Overlay should hide during window state transition", hiddenDuringTransition.get());

			Thread.sleep(180L);
			flushEdt();

			AtomicBoolean visibleAfterTransition = new AtomicBoolean();
			SwingUtilities.invokeAndWait(() ->
				visibleAfterTransition.set(overlay.getWindowForTest().isVisible())
			);
			assertTrue("Overlay should reattach and become visible after state transition settles", visibleAfterTransition.get());
		}
		finally
		{
			overlay.dispose();
			flushEdt();
			if (frameHolder[0] != null)
			{
				SwingUtilities.invokeAndWait(() -> frameHolder[0].dispose());
			}
		}
	}

	@Test
	public void testNonMacOverlayStaysVisibleWhenOwnerDeactivated() throws Exception
	{
		Assume.assumeFalse("Requires non-headless AWT environment", GraphicsEnvironment.isHeadless());

		JFrame[] frameHolder = new JFrame[1];
		Canvas[] canvasHolder = new Canvas[1];
		LoginVolumeOverlayWindow overlay = new LoginVolumeOverlayWindow(
			(vol, dragging) -> {},
			hovered -> {},
			false,
			60,
			80
		);

		try
		{
			SwingUtilities.invokeAndWait(() ->
			{
				JFrame frame = new JFrame("Overlay Windows Multi-Monitor Test");
				frame.setLayout(new BorderLayout());
				Canvas canvas = new Canvas();
				canvas.setPreferredSize(new Dimension(765, 503));
				frame.add(canvas, BorderLayout.CENTER);
				frame.pack();
				frame.setLocation(-2000, -2000);
				frame.setVisible(true);
				frameHolder[0] = frame;
				canvasHolder[0] = canvas;
			});

			Rectangle bounds = VolumePillRenderer.getLoginPillBufferBounds(765);
			overlay.update(canvasHolder[0], true, 40, false, true, false, bounds, 1.0, 1.0);
			flushEdt();

			SwingUtilities.invokeAndWait(() ->
			{
				WindowEvent deactivated = new WindowEvent(frameHolder[0], WindowEvent.WINDOW_DEACTIVATED);
				frameHolder[0].dispatchEvent(deactivated);
			});
			flushEdt();

			AtomicBoolean stillVisible = new AtomicBoolean();
			SwingUtilities.invokeAndWait(() ->
				stillVisible.set(overlay.getWindowForTest().isVisible())
			);
			assertTrue("Non-macOS overlay should stay visible when owner loses focus", stillVisible.get());
		}
		finally
		{
			overlay.dispose();
			flushEdt();
			if (frameHolder[0] != null)
			{
				SwingUtilities.invokeAndWait(() -> frameHolder[0].dispose());
			}
		}
	}

	private static void flushEdt() throws Exception
	{
		SwingUtilities.invokeAndWait(() -> {});
	}
}
