package com.loginmusicvolume;

import java.awt.Canvas;
import java.awt.Color;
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
import java.awt.image.BufferedImage;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import javax.swing.JPanel;
import javax.swing.JWindow;
import javax.swing.SwingUtilities;

/**
 * Manages a non-focusable Swing overlay window anchored over the RuneLite canvas
 * on the login screen so the volume slider composites cleanly above Software, GPU,
 * and 117 HD renderers as well as Stretched Mode.
 */
final class LoginVolumeOverlayWindow
{
	private final BiConsumer<Integer, Boolean> onVolumeInput;
	private final Consumer<Boolean> onHoverChanged;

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
			repositionOnEdt();
		}

		@Override
		public void componentResized(ComponentEvent e)
		{
			repositionOnEdt();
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
			repositionOnEdt();
		}

		@Override
		public void ancestorResized(HierarchyEvent e)
		{
			repositionOnEdt();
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
			repositionOnEdt();
		}

		@Override
		public void componentResized(ComponentEvent e)
		{
			repositionOnEdt();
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
			applyVisibilityAndPositionOnEdt();
		}

		@Override
		public void windowClosing(WindowEvent e)
		{
			hideWindowOnEdt();
		}
	};

	LoginVolumeOverlayWindow(
		BiConsumer<Integer, Boolean> onVolumeInput,
		Consumer<Boolean> onHoverChanged)
	{
		this.onVolumeInput = onVolumeInput;
		this.onHoverChanged = onHoverChanged;
	}

	boolean isDragging()
	{
		return dragging;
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
			if (dragging)
			{
				dragging = false;
			}
			if (panelHovered)
			{
				panelHovered = false;
				onHoverChanged.accept(false);
			}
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
		SwingUtilities.invokeLater(() ->
		{
			desiredVisible = false;
			dragging = false;
			panelHovered = false;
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
		repositionOnEdt();

		if (window != null && !window.isVisible())
		{
			window.setVisible(true);
		}
		if (panel != null)
		{
			panel.repaint();
		}
	}

	private void repositionOnEdt()
	{
		if (disposed || !desiredVisible || window == null || activeCanvas == null || !activeCanvas.isShowing() || bufferBounds == null)
		{
			return;
		}

		Window owner = SwingUtilities.getWindowAncestor(activeCanvas);
		if (owner == null || !owner.isShowing() || isOwnerIconified(owner))
		{
			hideWindowOnEdt();
			return;
		}

		final Point canvasScreenLoc;
		try
		{
			canvasScreenLoc = activeCanvas.getLocationOnScreen();
		}
		catch (IllegalComponentStateException ex)
		{
			hideWindowOnEdt();
			return;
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
	}

	private void hideWindowOnEdt()
	{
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
		newWindow.setFocusableWindowState(false);
		newWindow.setFocusable(false);
		newWindow.setAutoRequestFocus(false);
		try
		{
			newWindow.setBackground(translucentSupported ? new Color(0, 0, 0, 0) : new Color(48, 50, 55));
		}
		catch (UnsupportedOperationException | IllegalArgumentException ex)
		{
			translucentSupported = false;
			newWindow.setBackground(new Color(48, 50, 55));
		}

		if (panel == null)
		{
			panel = new SliderPanel();
		}
		newWindow.setContentPane(panel);

		window = newWindow;
		boundOwner = owner;
		owner.addComponentListener(ownerComponentListener);
		owner.addWindowListener(ownerWindowListener);
	}

	private void attachCanvasListeners(Canvas canvas)
	{
		if (boundCanvas == canvas)
		{
			return;
		}
		detachCanvasListeners();
		boundCanvas = canvas;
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
	}

	private void detachOwnerListeners()
	{
		if (boundOwner != null)
		{
			boundOwner.removeComponentListener(ownerComponentListener);
			boundOwner.removeWindowListener(ownerWindowListener);
			boundOwner = null;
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
