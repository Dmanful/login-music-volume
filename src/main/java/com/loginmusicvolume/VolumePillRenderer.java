package com.loginmusicvolume;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.Random;
import net.runelite.client.ui.FontManager;

/**
 * Pure-Java2D renderer and native-buffer geometry for the OSRS login screen
 * carved slate-stone volume slider pill.
 */
final class VolumePillRenderer
{
	static final int PILL_WIDTH = 136;
	static final int PILL_HEIGHT = 35;
	static final int PILL_GAP = 5;
	static final double CORNER_RADIUS = 7.5;

	static final int FIXED_CANVAS_WIDTH = 765;
	static final int MUTE_BUTTON_X_OFFSET = 725;
	static final int MUTE_BUTTON_Y = 463;
	static final int MUTE_BUTTON_SIZE = 35;

	static final int NATIVE_MUTE_ZONE_LEFT_OFFSET = 715;
	static final int NATIVE_MUTE_ZONE_RIGHT_OFFSET = 765;
	static final int NATIVE_MUTE_ZONE_TOP = 453;
	static final int NATIVE_MUTE_ZONE_BOTTOM = 503;

	private static final int TRACK_X = 9;
	private static final int TRACK_Y = 14;
	private static final int TRACK_WIDTH = 82;
	private static final int TRACK_HEIGHT = 7;

	private static final int KNOB_WIDTH = 7;
	private static final int KNOB_HEIGHT = 15;

	private static final int OUTER_BORDER_RGB = 0xFF000000;
	private static final int BEVEL_LIGHT_RGB = 0xFF7B7F88;
	private static final int BEVEL_DARK_RGB = 0xFF1F2125;

	private static final Color TRACK_BG = new Color(24, 26, 29);
	private static final Color TRACK_SHADOW = new Color(13, 14, 16);
	private static final Color TRACK_LIP = new Color(78, 81, 88);

	private static final Color FILL_ACTIVE_TOP = new Color(148, 153, 162);
	private static final Color FILL_ACTIVE_BOTTOM = new Color(96, 100, 108);
	private static final Color FILL_ACTIVE_SPECULAR = new Color(174, 179, 188);

	private static final Color FILL_MUTED_TOP = new Color(96, 62, 62);
	private static final Color FILL_MUTED_BOTTOM = new Color(68, 44, 44);

	private static final Color KNOB_FACE_IDLE = new Color(130, 134, 142);
	private static final Color KNOB_FACE_ACTIVE = new Color(164, 169, 178);
	private static final Color KNOB_BEVEL_IDLE = new Color(190, 195, 204);
	private static final Color KNOB_BEVEL_ACTIVE = new Color(222, 226, 234);
	private static final Color KNOB_SHADOW = new Color(58, 60, 66);
	private static final Color KNOB_BORDER = new Color(16, 17, 19);

	private static final Color TEXT_WHITE = new Color(255, 255, 255);
	private static final Color TEXT_MUTED = new Color(205, 130, 130);

	private static final BufferedImage STONE_PLAQUE_TRANSLUCENT = createStonePlaque(true);
	private static final BufferedImage STONE_PLAQUE_OPAQUE = createStonePlaque(false);

	private VolumePillRenderer()
	{
	}

	static int getLoginXPadding(int canvasWidth)
	{
		return (canvasWidth - FIXED_CANVAS_WIDTH) / 2;
	}

	static Rectangle getLoginPillBufferBounds(int canvasWidth)
	{
		int muteX = getLoginXPadding(canvasWidth) + MUTE_BUTTON_X_OFFSET;
		int pillX = muteX - PILL_GAP - PILL_WIDTH;
		return new Rectangle(pillX, MUTE_BUTTON_Y, PILL_WIDTH, PILL_HEIGHT);
	}

	static Rectangle getNativeMuteBufferBounds(int canvasWidth)
	{
		int pad = getLoginXPadding(canvasWidth);
		return new Rectangle(
			pad + NATIVE_MUTE_ZONE_LEFT_OFFSET,
			NATIVE_MUTE_ZONE_TOP,
			NATIVE_MUTE_ZONE_RIGHT_OFFSET - NATIVE_MUTE_ZONE_LEFT_OFFSET,
			NATIVE_MUTE_ZONE_BOTTOM - NATIVE_MUTE_ZONE_TOP
		);
	}

	static Rectangle getTrackBounds(int pillWidth, int pillHeight)
	{
		if (pillWidth == PILL_WIDTH && pillHeight == PILL_HEIGHT)
		{
			return new Rectangle(TRACK_X, TRACK_Y, TRACK_WIDTH, TRACK_HEIGHT);
		}
		int tx = Math.max(4, Math.round(pillWidth * (TRACK_X / (float) PILL_WIDTH)));
		int tw = Math.max(20, Math.round(pillWidth * (TRACK_WIDTH / (float) PILL_WIDTH)));
		int th = Math.max(5, Math.round(pillHeight * (TRACK_HEIGHT / (float) PILL_HEIGHT)));
		int ty = (pillHeight - th) / 2;
		return new Rectangle(tx, ty, tw, th);
	}

	static int percentFromLocalX(int localX, int panelWidth)
	{
		double nativeX = localX * (PILL_WIDTH / (double) Math.max(1, panelWidth));
		double ratio = (nativeX - TRACK_X) / (double) TRACK_WIDTH;
		double clamped = Math.max(0.0, Math.min(1.0, ratio));
		return (int) Math.round(clamped * 100.0);
	}

	static BufferedImage createNativeBuffer()
	{
		return new BufferedImage(PILL_WIDTH, PILL_HEIGHT, BufferedImage.TYPE_INT_ARGB);
	}

	static void render(
		Graphics2D g,
		int x,
		int y,
		int width,
		int height,
		int volumePercent,
		boolean hovered,
		boolean dragging,
		boolean trackStopped,
		boolean translucentBackground,
		boolean nearestNeighbor)
	{
		render(
			g,
			null,
			x,
			y,
			width,
			height,
			volumePercent,
			hovered,
			dragging,
			trackStopped,
			translucentBackground,
			nearestNeighbor
		);
	}

	static void render(
		Graphics2D g,
		BufferedImage scratchBuffer,
		int x,
		int y,
		int width,
		int height,
		int volumePercent,
		boolean hovered,
		boolean dragging,
		boolean trackStopped,
		boolean translucentBackground,
		boolean nearestNeighbor)
	{
		if (width <= 4 || height <= 4)
		{
			return;
		}

		BufferedImage nativeImg = (scratchBuffer != null
			&& scratchBuffer.getWidth() == PILL_WIDTH
			&& scratchBuffer.getHeight() == PILL_HEIGHT)
			? scratchBuffer
			: createNativeBuffer();

		renderNative(nativeImg, volumePercent, hovered, dragging, trackStopped, translucentBackground);

		Graphics2D g2 = (Graphics2D) g.create();
		try
		{
			g2.setRenderingHint(
				RenderingHints.KEY_INTERPOLATION,
				nearestNeighbor
					? RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR
					: RenderingHints.VALUE_INTERPOLATION_BILINEAR
			);
			g2.drawImage(nativeImg, x, y, width, height, null);
		}
		finally
		{
			g2.dispose();
		}
	}

	private static void renderNative(
		BufferedImage target,
		int volumePercent,
		boolean hovered,
		boolean dragging,
		boolean trackStopped,
		boolean translucentBackground)
	{
		Graphics2D g2 = target.createGraphics();
		try
		{
			if (translucentBackground)
			{
				g2.setComposite(AlphaComposite.Src);
				g2.setColor(new Color(0, 0, 0, 0));
				g2.fillRect(0, 0, PILL_WIDTH, PILL_HEIGHT);
				g2.setComposite(AlphaComposite.SrcOver);
			}

			g2.drawImage(
				translucentBackground ? STONE_PLAQUE_TRANSLUCENT : STONE_PLAQUE_OPAQUE,
				0,
				0,
				null
			);

			int clampedVol = Math.max(0, Math.min(100, volumePercent));
			int tx = TRACK_X;
			int ty = TRACK_Y;
			int tw = TRACK_WIDTH;
			int th = TRACK_HEIGHT;

			// Recessed dark slate track groove
			g2.setColor(TRACK_BG);
			g2.fillRect(tx, ty, tw, th);

			// Active fill inside groove
			int innerMaxW = tw - 2;
			int fillW = (int) Math.round(innerMaxW * (clampedVol / 100.0));
			if (fillW > 0)
			{
				Color top = (trackStopped && clampedVol > 0) ? FILL_MUTED_TOP : FILL_ACTIVE_TOP;
				Color bottom = (trackStopped && clampedVol > 0) ? FILL_MUTED_BOTTOM : FILL_ACTIVE_BOTTOM;
				g2.setPaint(new GradientPaint(tx + 1, ty + 1, top, tx + 1, ty + th - 1, bottom));
				g2.fillRect(tx + 1, ty + 1, fillW, th - 2);

				if (!(trackStopped && clampedVol > 0))
				{
					g2.setColor(FILL_ACTIVE_SPECULAR);
					g2.drawLine(tx + 1, ty + 1, tx + fillW, ty + 1);
				}
			}

			// Track inner bevel (top/left shadow, bottom/right lip)
			g2.setColor(TRACK_SHADOW);
			g2.drawLine(tx, ty, tx + tw - 1, ty);
			g2.drawLine(tx, ty, tx, ty + th - 1);
			g2.setColor(TRACK_LIP);
			g2.drawLine(tx + 1, ty + th - 1, tx + tw - 1, ty + th - 1);
			g2.drawLine(tx + tw - 1, ty + 1, tx + tw - 1, ty + th - 1);

			// Carved 3D stone slider knob
			int knobCenterX = tx + 1 + fillW;
			int knobX = Math.max(tx - 1, Math.min(tx + tw - KNOB_WIDTH + 1, knobCenterX - KNOB_WIDTH / 2));
			int knobY = (PILL_HEIGHT - KNOB_HEIGHT) / 2;
			boolean active = hovered || dragging;

			g2.setColor(active ? KNOB_FACE_ACTIVE : KNOB_FACE_IDLE);
			g2.fillRect(knobX + 1, knobY + 1, KNOB_WIDTH - 2, KNOB_HEIGHT - 2);
			g2.setColor(active ? KNOB_BEVEL_ACTIVE : KNOB_BEVEL_IDLE);
			g2.drawLine(knobX + 1, knobY + 1, knobX + KNOB_WIDTH - 2, knobY + 1);
			g2.drawLine(knobX + 1, knobY + 1, knobX + 1, knobY + KNOB_HEIGHT - 2);
			g2.setColor(KNOB_SHADOW);
			g2.drawLine(knobX + 2, knobY + KNOB_HEIGHT - 2, knobX + KNOB_WIDTH - 2, knobY + KNOB_HEIGHT - 2);
			g2.drawLine(knobX + KNOB_WIDTH - 2, knobY + 2, knobX + KNOB_WIDTH - 2, knobY + KNOB_HEIGHT - 2);
			g2.setColor(KNOB_BORDER);
			g2.drawRect(knobX, knobY, KNOB_WIDTH - 1, KNOB_HEIGHT - 1);

			// Crisp native OSRS bitmap text readout with 1px black drop shadow
			String label = (trackStopped && clampedVol > 0) ? "Mute" : clampedVol + "%";
			Font baseFont = FontManager.getRunescapeSmallFont();
			Font textFont = (baseFont != null ? baseFont : new Font(Font.SANS_SERIF, Font.PLAIN, 16))
				.deriveFont(16f);
			g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
			g2.setFont(textFont);

			FontMetrics fm = g2.getFontMetrics();
			int labelMinX = tx + tw + 4;
			int labelRight = PILL_WIDTH - 6;
			int textW = fm.stringWidth(label);
			int textX = Math.max(labelMinX, labelRight - textW);
			int textY = (PILL_HEIGHT - fm.getHeight()) / 2 + fm.getAscent();

			g2.setColor(Color.BLACK);
			g2.drawString(label, textX + 1, textY + 1);
			g2.setColor((trackStopped && clampedVol > 0) ? TEXT_MUTED : TEXT_WHITE);
			g2.drawString(label, textX, textY);
		}
		finally
		{
			g2.dispose();
		}
	}

	private static BufferedImage createStonePlaque(boolean translucentCorners)
	{
		BufferedImage img = new BufferedImage(PILL_WIDTH, PILL_HEIGHT, BufferedImage.TYPE_INT_ARGB);

		// Symmetric quarter-circle mask so all four corners match OSRS's rounded login buttons
		boolean[][] insideMask = buildPlaqueMask(translucentCorners);

		Random rng = new Random(0x4F535253L);
		int[] grain = new int[PILL_WIDTH * PILL_HEIGHT];
		for (int i = 0; i < grain.length; i++)
		{
			grain[i] = rng.nextInt(11) - 5;
		}

		for (int py = 0; py < PILL_HEIGHT; py++)
		{
			float t = py / (float) (PILL_HEIGHT - 1);
			int baseR = Math.round(74 + (45 - 74) * t);
			int baseG = Math.round(76 + (47 - 76) * t);
			int baseB = Math.round(82 + (52 - 82) * t);

			for (int px = 0; px < PILL_WIDTH; px++)
			{
				if (!insideMask[py][px])
				{
					img.setRGB(px, py, 0x00000000);
					continue;
				}

				int delta = grain[py * PILL_WIDTH + px];
				// Subtle horizontal mottled stone streaks like OSRS title buttons
				if (px > 0 && ((px + py * 3) & 3) == 0)
				{
					delta = (delta + grain[py * PILL_WIDTH + px - 1]) / 2;
				}

				int r = clampByte(baseR + delta);
				int g = clampByte(baseG + delta);
				int b = clampByte(baseB + delta);
				img.setRGB(px, py, 0xFF000000 | (r << 16) | (g << 8) | b);
			}
		}

		// Apply 1px inner bevel and 1px outer border respecting the shape mask
		for (int py = 0; py < PILL_HEIGHT; py++)
		{
			for (int px = 0; px < PILL_WIDTH; px++)
			{
				if (!isInside(img, px, py))
				{
					continue;
				}

				boolean topEdge = !isInside(img, px, py - 1);
				boolean bottomEdge = !isInside(img, px, py + 1);
				boolean leftEdge = !isInside(img, px - 1, py);
				boolean rightEdge = !isInside(img, px + 1, py);

				if (topEdge || bottomEdge || leftEdge || rightEdge)
				{
					img.setRGB(px, py, OUTER_BORDER_RGB);
				}
			}
		}

		// Second pass: 1px inner bevel just inside the outer border
		for (int py = 1; py < PILL_HEIGHT - 1; py++)
		{
			for (int px = 1; px < PILL_WIDTH - 1; px++)
			{
				int rgb = img.getRGB(px, py);
				if ((rgb >>> 24) == 0 || rgb == OUTER_BORDER_RGB)
				{
					continue;
				}

				boolean nearTop = img.getRGB(px, py - 1) == OUTER_BORDER_RGB;
				boolean nearLeft = img.getRGB(px - 1, py) == OUTER_BORDER_RGB;
				boolean nearBottom = img.getRGB(px, py + 1) == OUTER_BORDER_RGB;
				boolean nearRight = img.getRGB(px + 1, py) == OUTER_BORDER_RGB;

				if (nearTop || nearLeft)
				{
					img.setRGB(px, py, BEVEL_LIGHT_RGB);
				}
				else if (nearBottom || nearRight)
				{
					img.setRGB(px, py, BEVEL_DARK_RGB);
				}
			}
		}

		return img;
	}

	private static boolean[][] buildPlaqueMask(boolean translucentCorners)
	{
		boolean[][] mask = new boolean[PILL_HEIGHT][PILL_WIDTH];
		if (!translucentCorners)
		{
			for (int py = 0; py < PILL_HEIGHT; py++)
			{
				for (int px = 0; px < PILL_WIDTH; px++)
				{
					mask[py][px] = true;
				}
			}
			return mask;
		}

		double cxLeft = CORNER_RADIUS - 0.5;
		double cxRight = PILL_WIDTH - 1 - cxLeft;
		double cyTop = CORNER_RADIUS - 0.5;
		double cyBottom = PILL_HEIGHT - 1 - cyTop;
		double radiusSq = CORNER_RADIUS * CORNER_RADIUS;

		for (int py = 0; py < PILL_HEIGHT; py++)
		{
			double dy = 0.0;
			if (py < cyTop)
			{
				dy = cyTop - py;
			}
			else if (py > cyBottom)
			{
				dy = py - cyBottom;
			}

			for (int px = 0; px < PILL_WIDTH; px++)
			{
				double dx = 0.0;
				if (px < cxLeft)
				{
					dx = cxLeft - px;
				}
				else if (px > cxRight)
				{
					dx = px - cxRight;
				}
				mask[py][px] = (dx * dx + dy * dy) <= radiusSq;
			}
		}
		return mask;
	}

	private static boolean isInside(BufferedImage img, int x, int y)
	{
		if (x < 0 || y < 0 || x >= img.getWidth() || y >= img.getHeight())
		{
			return false;
		}
		return (img.getRGB(x, y) >>> 24) != 0;
	}

	private static int clampByte(int value)
	{
		return Math.max(0, Math.min(255, value));
	}
}
