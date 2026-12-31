package com.loginmusicvolume;

import java.awt.AlphaComposite;
import java.awt.Canvas;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Frame;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.IllegalComponentStateException;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.HierarchyBoundsAdapter;
import java.awt.event.HierarchyEvent;
import java.awt.event.HierarchyListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.event.WindowStateListener;
import java.awt.image.BufferedImage;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import javax.swing.JPanel;
import javax.swing.JWindow;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import net.runelite.client.util.OSType;

/**
 * Manages a non-focusable Swing overlay window anchored over the RuneLite canvas
 * on the login screen so the volume slider composites cleanly above Software, GPU,
 * and 117 HD renderers as well as Stretched Mode.
 */
final class LoginVolumeOverlayWindow
{
	static final int RESIZE_SETTLE_DELAY_MS = 120;
	static final int STATE_TRANSITION_SETTLE_DELAY_MS = 200;
	static final String MAC_HIDES_ON_DEACTIVATE_PROPERTY = "Window.hidesOnDeactivate";
	static final String MAC_WINDOW_SHADOW_PROPERTY = "Window.shadow";

	private static final Color TRANSPARENT = new Color(0, 0, 0, 0);
	private static final Color FALLBACK_OPAQUE_BG = new Color(48, 50, 55);

	private final BiConsumer<Integer, Boolean> onVolumeInput;
	private final Consumer<Boolean> onHoverChanged;
	private final boolean macOs;
	private final int resizeSettleDelayMs;
	private final int stateTransitionSettleDelayMs;

	private JWindow window;
	private SliderPanel panel;
	private Window boundOwner;
	private Canvas boundCanvas;
	private boolean translucentSupported;

	// Tracked on Swing EDT
	private Canvas activeCanvas;
	private boolean desiredVisible;
	private int volumePercent = 20;
	private boolean trackStopped;
	private boolean scrollEnabled = true;
	private boolean stretchedFast;
	private Rectangle bufferBounds;
	private double scaleX = 1.0;
	private double scaleY = 1.0;
	private Dimension lastObservedCanvasSize;
	private Dimension lastObservedOwnerSize;
	private Point lastObservedCanvasScreenLocation;
	private Point lastObservedOwnerLocation;
	private Timer settleTimer;
	private boolean settlingResize;
	private boolean pendingReattach;

	private boolean panelHovered;
	private volatile boolean dragging;
	private volatile boolean disposed;

	// Last snapshot submitted from client thread to avoid redundant invokeLater calls
	private Canvas lastSubmittedCanvas;
	private boolean lastSubmittedVisible;
	private int lastSubmittedVolume = -1;
	private boolean lastSubmittedStopped;
	private boolean lastSubmittedScroll;
	private boolean lastSubmittedFast;
	private Rectangle lastSubmittedBufferBounds;
	private double lastSubmittedScaleX = -1.0;
	private double lastSubmittedScaleY = -1.0;

	private final ComponentAdapter canvasComponentListener = new ComponentAdapter()
	{
		@Override
		public void componentMoved(ComponentEvent e)
		{
			handleCanvasMovedOnEdt();
		}

		@Override
		public void componentResized(ComponentEvent e)
		{
			handleCanvasResizedOnEdt();
		}

		@Override
		public void componentShown(ComponentEvent e)
		{
			applyVisibilityAndPositionOnEdt();
		}

		@Override
		public void componentHidden(ComponentEvent e)
		{
			hideWindowOnEdt();
		}
	};

	private final HierarchyBoundsAdapter canvasBoundsListener = new HierarchyBoundsAdapter()
	{
		@Override
		public void ancestorMoved(HierarchyEvent e)
		{
			handleCanvasOrOwnerMovedOnEdt();
		}

		@Override
		public void ancestorResized(HierarchyEvent e)
		{
			handleCanvasOrOwnerResizedOnEdt();
		}
	};

	private final HierarchyListener canvasHierarchyListener = e ->
	{
		if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0)
		{
			applyVisibilityAndPositionOnEdt();
		}
	};

	private final ComponentAdapter ownerComponentListener = new ComponentAdapter()
	{
		@Override
		public void componentMoved(ComponentEvent e)
		{
			handleOwnerMovedOnEdt();
		}

		@Override
		public void componentResized(ComponentEvent e)
		{
			handleOwnerResizedOnEdt();
		}

		@Override
		public void componentShown(ComponentEvent e)
		{
			applyVisibilityAndPositionOnEdt();
		}

		@Override
		public void componentHidden(ComponentEvent e)
		{
			hideWindowOnEdt();
		}
	};

	private final WindowAdapter ownerWindowListener = new WindowAdapter()
	{
		@Override
		public void windowIconified(WindowEvent e)
		{
			hideWindowOnEdt();
		}

		@Override
		public void windowDeiconified(WindowEvent e)
		{
			beginResizeSettleOnEdt(stateTransitionSettleDelayMs, true);
		}

		@Override
		public void windowActivated(WindowEvent e)
		{
			if (macOs)
			{
				applyVisibilityAndPositionOnEdt();
			}
		}

		@Override
		public void windowDeactivated(WindowEvent e)
		{
			if (shouldHideOnDeactivate(macOs, e.getOppositeWindow(), window))
			{
				hideWindowOnEdt();
			}
		}

		@Override
		public void windowClosing(WindowEvent e)
		{
			hideWindowOnEdt();
		}
	};

	private final WindowStateListener ownerWindowStateListener = this::handleOwnerStateChangedOnEdt;

	LoginVolumeOverlayWindow(
		BiConsumer<Integer, Boolean> onVolumeInput,
		Consumer<Boolean> onHoverChanged)
	{
		this(
			onVolumeInput,
			onHoverChanged,
			OSType.getOSType() == OSType.MacOS,
			RESIZE_SETTLE_DELAY_MS,
			STATE_TRANSITION_SETTLE_DELAY_MS
		);
	}

	LoginVolumeOverlayWindow(
		BiConsumer<Integer, Boolean> onVolumeInput,
		Consumer<Boolean> onHoverChanged,
		boolean macOs,
		int resizeSettleDelayMs,
		int stateTransitionSettleDelayMs)
	{
		this.onVolumeInput = onVolumeInput;
		this.onHoverChanged = onHoverChanged;
		this.macOs = macOs;
		this.resizeSettleDelayMs = Math.max(0, resizeSettleDelayMs);
		this.stateTransitionSettleDelayMs = Math.max(0, stateTransitionSettleDelayMs);
	}

	boolean isDragging()
	{
		return dragging;
	}

	JWindow getWindowForTest()
	{
		return window;
	}

	boolean isSettlingResizeForTest()
	{
		return settlingResize;
	}

	void hide()
	{
		if (disposed || !lastSubmittedVisible)
		{
			return;
		}
		lastSubmittedVisible = false;
		runOnEdt(() ->
		{
			desiredVisible = false;
			hideWindowOnEdt();
		});
	}

	void update(
		Canvas canvas,
		boolean visible,
		int volume,
		boolean stopped,
		boolean scroll,
		boolean fastStretch,
		Rectangle pillBufferBounds,
		double sx,
		double sy)
	{
		if (disposed)
		{
			return;
		}
		if (!visible)
		{
			hide();
			return;
		}

		boolean unchanged = lastSubmittedVisible
			&& lastSubmittedCanvas == canvas
			&& lastSubmittedVolume == volume
			&& lastSubmittedStopped == stopped
			&& lastSubmittedScroll == scroll
			&& lastSubmittedFast == fastStretch
			&& Objects.equals(lastSubmittedBufferBounds, pillBufferBounds)
			&& Double.compare(lastSubmittedScaleX, sx) == 0
			&& Double.compare(lastSubmittedScaleY, sy) == 0;

		if (unchanged)
		{
			return;
		}

		lastSubmittedCanvas = canvas;
		lastSubmittedVisible = true;
		lastSubmittedVolume = volume;
		lastSubmittedStopped = stopped;
		lastSubmittedScroll = scroll;
		lastSubmittedFast = fastStretch;
		lastSubmittedBufferBounds = pillBufferBounds == null ? null : new Rectangle(pillBufferBounds);
		lastSubmittedScaleX = sx;
		lastSubmittedScaleY = sy;

		Rectangle boundsCopy = lastSubmittedBufferBounds == null ? null : new Rectangle(lastSubmittedBufferBounds);
		runOnEdt(() ->
		{
			if (disposed)
			{
				return;
			}
			activeCanvas = canvas;
			desiredVisible = true;
			if (!dragging)
			{
				volumePercent = volume;
			}
			trackStopped = stopped;
			scrollEnabled = scroll;
			stretchedFast = fastStretch;
			bufferBounds = boundsCopy;
			scaleX = sx;
			scaleY = sy;
			applyVisibilityAndPositionOnEdt();
		});
	}

	void dispose()
	{
		disposed = true;
		lastSubmittedVisible = false;
		lastSubmittedCanvas = null;
		runOnEdt(() ->
		{
			desiredVisible = false;
			dragging = false;
			panelHovered = false;
			stopSettleTimerOnEdt();
			detachCanvasListeners();
			detachOwnerListeners();
			if (window != null)
			{
				window.setVisible(false);
				window.dispose();
				window = null;
				panel = null;
			}
			activeCanvas = null;
		});
	}

	private void applyVisibilityAndPositionOnEdt()
	{
		if (disposed || !desiredVisible || activeCanvas == null || !activeCanvas.isShowing() || bufferBounds == null)
		{
			hideWindowOnEdt();
			return;
		}

		Window owner = SwingUtilities.getWindowAncestor(activeCanvas);
		if (owner == null || !owner.isShowing() || isOwnerIconified(owner))
		{
			hideWindowOnEdt();
			return;
		}

		attachCanvasListeners(activeCanvas);
		ensureWindowForOwner(owner);

		if (settlingResize || isOwnerInactiveOnMac(owner))
		{
			hideWindowOnEdt();
			return;
		}

		if (!repositionOnEdt())
		{
			return;
		}

		if (window != null && !window.isVisible())
		{
			window.setVisible(true);
		}
		if (panel != null)
		{
			panel.repaint();
		}
	}

	private boolean repositionOnEdt()
	{
		if (disposed || !desiredVisible || settlingResize || window == null || activeCanvas == null || !activeCanvas.isShowing() || bufferBounds == null)
		{
			return false;
		}

		Window owner = SwingUtilities.getWindowAncestor(activeCanvas);
		if (owner == null || !owner.isShowing() || isOwnerIconified(owner) || isOwnerInactiveOnMac(owner))
		{
			hideWindowOnEdt();
			return false;
		}

		final Point canvasScreenLoc;
		try
		{
			canvasScreenLoc = activeCanvas.getLocationOnScreen();
		}
		catch (IllegalComponentStateException ex)
		{
			hideWindowOnEdt();
			return false;
		}

		int x = canvasScreenLoc.x + (int) Math.round(bufferBounds.x * scaleX);
		int y = canvasScreenLoc.y + (int) Math.round(bufferBounds.y * scaleY);
		int w = Math.max(96, (int) Math.round(bufferBounds.width * scaleX));
		int h = Math.max(24, (int) Math.round(bufferBounds.height * scaleY));

		Rectangle target = new Rectangle(x, y, w, h);
		if (!target.equals(window.getBounds()))
		{
			window.setBounds(target);
			if (panel != null)
			{
				panel.revalidate();
				panel.repaint();
			}
		}
		return true;
	}

	private void handleOwnerStateChangedOnEdt(WindowEvent e)
	{
		if ((e.getNewState() & Frame.ICONIFIED) != 0)
		{
			hideWindowOnEdt();
			return;
		}
		if (e.getOldState() != e.getNewState())
		{
			beginResizeSettleOnEdt(stateTransitionSettleDelayMs, true);
		}
	}

	private void handleCanvasMovedOnEdt()
	{
		if (activeCanvas == null)
		{
			return;
		}
		Point current = getCanvasScreenLocationSafe(activeCanvas);
		if (current == null)
		{
			hideWindowOnEdt();
			return;
		}
		if (Objects.equals(lastObservedCanvasScreenLocation, current))
		{
			repositionOnEdt();
			return;
		}
		lastObservedCanvasScreenLocation = current;
		beginResizeSettleOnEdt(resizeSettleDelayMs, macOs);
	}

	private void handleOwnerMovedOnEdt()
	{
		if (boundOwner == null)
		{
			return;
		}
		Point current = boundOwner.getLocation();
		if (Objects.equals(lastObservedOwnerLocation, current))
		{
			repositionOnEdt();
			return;
		}
		lastObservedOwnerLocation = current;
		if (activeCanvas != null)
		{
			lastObservedCanvasScreenLocation = getCanvasScreenLocationSafe(activeCanvas);
		}
		beginResizeSettleOnEdt(resizeSettleDelayMs, macOs);
	}

	private void handleCanvasOrOwnerMovedOnEdt()
	{
		boolean changed = false;
		if (activeCanvas != null)
		{
			Point currentCanvasLoc = getCanvasScreenLocationSafe(activeCanvas);
			if (currentCanvasLoc == null)
			{
				hideWindowOnEdt();
				return;
			}
			if (!Objects.equals(lastObservedCanvasScreenLocation, currentCanvasLoc))
			{
				lastObservedCanvasScreenLocation = currentCanvasLoc;
				changed = true;
			}
		}
		if (boundOwner != null)
		{
			Point currentOwnerLoc = boundOwner.getLocation();
			if (!Objects.equals(lastObservedOwnerLocation, currentOwnerLoc))
			{
				lastObservedOwnerLocation = currentOwnerLoc;
				changed = true;
			}
		}
		if (changed)
		{
			beginResizeSettleOnEdt(resizeSettleDelayMs, macOs);
		}
		else
		{
			repositionOnEdt();
		}
	}

	private void handleCanvasResizedOnEdt()
	{
		if (activeCanvas == null)
		{
			return;
		}
		Dimension current = activeCanvas.getSize();
		if (Objects.equals(lastObservedCanvasSize, current))
		{
			repositionOnEdt();
			return;
		}
		lastObservedCanvasSize = current;
		beginResizeSettleOnEdt(resizeSettleDelayMs, macOs);
	}

	private void handleOwnerResizedOnEdt()
	{
		if (boundOwner == null)
		{
			return;
		}
		Dimension current = boundOwner.getSize();
		if (Objects.equals(lastObservedOwnerSize, current))
		{
			repositionOnEdt();
			return;
		}
		lastObservedOwnerSize = current;
		beginResizeSettleOnEdt(resizeSettleDelayMs, macOs);
	}

	private void handleCanvasOrOwnerResizedOnEdt()
	{
		boolean changed = false;
		if (activeCanvas != null)
		{
			Dimension currentCanvas = activeCanvas.getSize();
			if (!Objects.equals(lastObservedCanvasSize, currentCanvas))
			{
				lastObservedCanvasSize = currentCanvas;
				changed = true;
			}
		}
		if (boundOwner != null)
		{
			Dimension currentOwner = boundOwner.getSize();
			if (!Objects.equals(lastObservedOwnerSize, currentOwner))
			{
				lastObservedOwnerSize = currentOwner;
				changed = true;
			}
		}
		if (changed)
		{
			beginResizeSettleOnEdt(resizeSettleDelayMs, macOs);
		}
		else
		{
			repositionOnEdt();
		}
	}

	private void beginResizeSettleOnEdt(int delayMs, boolean reattach)
	{
		if (disposed)
		{
			return;
		}

		settlingResize = true;
		if (reattach)
		{
			pendingReattach = true;
		}
		hideWindowOnEdt();

		if (delayMs <= 0)
		{
			finishResizeSettleOnEdt();
			return;
		}

		if (settleTimer == null)
		{
			settleTimer = new Timer(delayMs, evt -> finishResizeSettleOnEdt());
			settleTimer.setRepeats(false);
		}
		else
		{
			settleTimer.setInitialDelay(delayMs);
		}
		settleTimer.restart();
	}

	private void finishResizeSettleOnEdt()
	{
		if (disposed)
		{
			return;
		}

		settlingResize = false;
		boolean reattach = pendingReattach;
		pendingReattach = false;

		if (activeCanvas != null)
		{
			lastObservedCanvasSize = activeCanvas.getSize();
			lastObservedCanvasScreenLocation = getCanvasScreenLocationSafe(activeCanvas);
		}
		if (boundOwner != null)
		{
			lastObservedOwnerSize = boundOwner.getSize();
			lastObservedOwnerLocation = boundOwner.getLocation();
		}

		if (reattach)
		{
			hideWindowOnEdt();
		}
		applyVisibilityAndPositionOnEdt();
	}

	private void stopSettleTimerOnEdt()
	{
		settlingResize = false;
		pendingReattach = false;
		if (settleTimer != null)
		{
			settleTimer.stop();
			settleTimer = null;
		}
	}

	private void hideWindowOnEdt()
	{
		if (dragging)
		{
			dragging = false;
		}
		if (panelHovered)
		{
			panelHovered = false;
			onHoverChanged.accept(false);
		}
		if (window != null && window.isVisible())
		{
			window.setVisible(false);
		}
	}

	private void ensureWindowForOwner(Window owner)
	{
		if (window != null && boundOwner == owner)
		{
			return;
		}

		detachOwnerListeners();
		if (window != null)
		{
			window.setVisible(false);
			window.dispose();
			window = null;
		}

		translucentSupported = isPerPixelTranslucencySupported(owner);

		JWindow newWindow = new JWindow(owner);
		configureWindowForPlatform(newWindow, macOs);
		newWindow.setFocusableWindowState(false);
		newWindow.setFocusable(false);
		newWindow.setAutoRequestFocus(false);
		try
		{
			newWindow.setBackground(translucentSupported ? TRANSPARENT : FALLBACK_OPAQUE_BG);
		}
		catch (UnsupportedOperationException | IllegalArgumentException ex)
		{
			translucentSupported = false;
			newWindow.setBackground(FALLBACK_OPAQUE_BG);
		}

		if (translucentSupported)
		{
			newWindow.getRootPane().setOpaque(false);
			newWindow.getRootPane().setBackground(TRANSPARENT);
			newWindow.getLayeredPane().setOpaque(false);
			newWindow.getLayeredPane().setBackground(TRANSPARENT);
		}

		if (panel == null)
		{
			panel = new SliderPanel();
		}
		panel.setOpaque(!translucentSupported);
		panel.setBackground(translucentSupported ? TRANSPARENT : FALLBACK_OPAQUE_BG);
		newWindow.setContentPane(panel);

		window = newWindow;
		boundOwner = owner;
		lastObservedOwnerSize = owner.getSize();
		lastObservedOwnerLocation = owner.getLocation();
		owner.addComponentListener(ownerComponentListener);
		owner.addWindowListener(ownerWindowListener);
		owner.addWindowStateListener(ownerWindowStateListener);
	}

	static void configureWindowForPlatform(JWindow target, boolean macOs)
	{
		if (macOs)
		{
			// On macOS OpenJDK, Window.Type.POPUP sets IS_POPUP + NONACTIVATING so AppKit applies
			// NSWindowCollectionBehaviorFullScreenAuxiliary (allowing the overlay inside native
			// Full Screen Spaces) and creates a non-activating NSPanel.
			target.setType(Window.Type.POPUP);
			// Hide when RuneLite is not the active macOS app so the POPUP window level never floats
			// above other applications. Windows keeps standard owned-window behavior for multi-monitor use.
			target.getRootPane().putClientProperty(MAC_HIDES_ON_DEACTIVATE_PROPERTY, Boolean.TRUE);
			// Disable the rectangular native macOS drop shadow so rounded corners blend cleanly onto the canvas.
			target.getRootPane().putClientProperty(MAC_WINDOW_SHADOW_PROPERTY, Boolean.FALSE);
		}
	}

	private boolean isOwnerInactiveOnMac(Window owner)
	{
		return shouldHideForInactiveOwner(
			macOs,
			owner != null && owner.isActive(),
			window != null && window.isActive()
		);
	}

	static boolean shouldHideForInactiveOwner(boolean macOs, boolean ownerActive, boolean overlayActive)
	{
		return macOs && !ownerActive && !overlayActive;
	}

	static boolean shouldHideOnDeactivate(boolean macOs, Window oppositeWindow, Window overlayWindow)
	{
		return macOs && (overlayWindow == null || oppositeWindow != overlayWindow);
	}

	private void attachCanvasListeners(Canvas canvas)
	{
		if (boundCanvas == canvas)
		{
			return;
		}
		detachCanvasListeners();
		boundCanvas = canvas;
		lastObservedCanvasSize = canvas.getSize();
		lastObservedCanvasScreenLocation = getCanvasScreenLocationSafe(canvas);
		canvas.addComponentListener(canvasComponentListener);
		canvas.addHierarchyBoundsListener(canvasBoundsListener);
		canvas.addHierarchyListener(canvasHierarchyListener);
	}

	private void detachCanvasListeners()
	{
		if (boundCanvas != null)
		{
			boundCanvas.removeComponentListener(canvasComponentListener);
			boundCanvas.removeHierarchyBoundsListener(canvasBoundsListener);
			boundCanvas.removeHierarchyListener(canvasHierarchyListener);
			boundCanvas = null;
		}
		lastObservedCanvasSize = null;
		lastObservedCanvasScreenLocation = null;
	}

	private void detachOwnerListeners()
	{
		if (boundOwner != null)
		{
			boundOwner.removeComponentListener(ownerComponentListener);
			boundOwner.removeWindowListener(ownerWindowListener);
			boundOwner.removeWindowStateListener(ownerWindowStateListener);
			boundOwner = null;
		}
		lastObservedOwnerSize = null;
		lastObservedOwnerLocation = null;
	}

	private static Point getCanvasScreenLocationSafe(Canvas canvas)
	{
		if (canvas == null || !canvas.isShowing())
		{
			return null;
		}
		try
		{
			return canvas.getLocationOnScreen();
		}
		catch (IllegalComponentStateException ex)
		{
			return null;
		}
	}

	private static boolean isOwnerIconified(Window owner)
	{
		return owner instanceof Frame && (((Frame) owner).getExtendedState() & Frame.ICONIFIED) != 0;
	}

	private static boolean isPerPixelTranslucencySupported(Window owner)
	{
		try
		{
			GraphicsConfiguration gc = owner != null ? owner.getGraphicsConfiguration() : null;
			GraphicsDevice device = gc != null
				? gc.getDevice()
				: GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice();
			return device != null
				&& device.isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT);
		}
		catch (Exception ex)
		{
			return false;
		}
	}

	private static void runOnEdt(Runnable task)
	{
		if (SwingUtilities.isEventDispatchThread())
		{
			task.run();
		}
		else
		{
			SwingUtilities.invokeLater(task);
		}
	}

	private final class SliderPanel extends JPanel
	{
		private final BufferedImage nativeBuffer = VolumePillRenderer.createNativeBuffer();

		SliderPanel()
		{
			setOpaque(false);
			setFocusable(false);

			MouseAdapter mouseAdapter = new MouseAdapter()
			{
				@Override
				public void mousePressed(MouseEvent e)
				{
					if (!SwingUtilities.isLeftMouseButton(e))
					{
						return;
					}
					dragging = true;
					int next = VolumePillRenderer.percentFromLocalX(e.getX(), getWidth());
					volumePercent = next;
					repaint();
					onVolumeInput.accept(next, true);
				}

				@Override
				public void mouseDragged(MouseEvent e)
				{
					if (!dragging)
					{
						return;
					}
					int next = VolumePillRenderer.percentFromLocalX(e.getX(), getWidth());
					if (next != volumePercent)
					{
						volumePercent = next;
						repaint();
						onVolumeInput.accept(next, true);
					}
				}

				@Override
				public void mouseReleased(MouseEvent e)
				{
					if (!dragging || !SwingUtilities.isLeftMouseButton(e))
					{
						return;
					}
					dragging = false;
					int next = VolumePillRenderer.percentFromLocalX(e.getX(), getWidth());
					volumePercent = next;
					repaint();
					onVolumeInput.accept(next, false);
				}

				@Override
				public void mouseEntered(MouseEvent e)
				{
					panelHovered = true;
					repaint();
					onHoverChanged.accept(true);
				}

				@Override
				public void mouseExited(MouseEvent e)
				{
					panelHovered = false;
					repaint();
					onHoverChanged.accept(false);
				}

				@Override
				public void mouseWheelMoved(MouseWheelEvent e)
				{
					if (!scrollEnabled || e.getWheelRotation() == 0)
					{
						return;
					}
					int step = e.isShiftDown() ? 1 : 5;
					int delta = e.getWheelRotation() < 0 ? step : -step;
					int next = Math.max(0, Math.min(100, volumePercent + delta));
					volumePercent = next;
					repaint();
					onVolumeInput.accept(next, false);
					e.consume();
				}
			};

			addMouseListener(mouseAdapter);
			addMouseMotionListener(mouseAdapter);
			addMouseWheelListener(mouseAdapter);
		}

		@Override
		protected void paintComponent(Graphics g)
		{
			if (translucentSupported)
			{
				// Swing's RepaintManager reuses a shared VolatileImage across windows on macOS,
				// so clear stale dark pixels from the backing surface before painting rounded alpha corners.
				Graphics2D clear = (Graphics2D) g.create();
				try
				{
					clear.setComposite(AlphaComposite.Clear);
					clear.fillRect(0, 0, getWidth(), getHeight());
				}
				finally
				{
					clear.dispose();
				}
			}
			super.paintComponent(g);
			VolumePillRenderer.render(
				(Graphics2D) g,
				nativeBuffer,
				0,
				0,
				getWidth(),
				getHeight(),
				volumePercent,
				panelHovered,
				dragging,
				trackStopped,
				translucentSupported,
				stretchedFast
			);
		}
	}
}
