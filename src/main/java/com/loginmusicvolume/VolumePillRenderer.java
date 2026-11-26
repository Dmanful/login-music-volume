package com.loginmusicvolume;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import net.runelite.client.ui.FontManager;

/**
 * Shared pure-Java2D renderer and coordinate geometry for the OSRS-styled
 * login and welcome screen volume slider pill.
 */
final class VolumePillRenderer
{
	static final int PILL_WIDTH = 132;
	static final int PILL_HEIGHT = 30;
	static final int PILL_GAP = 6;

	static final int FIXED_CANVAS_WIDTH = 765;
	static final int MUTE_BUTTON_X_OFFSET = 725;
	static final int MUTE_BUTTON_Y = 463;
	static final int MUTE_BUTTON_SIZE = 36;

	static final int NATIVE_MUTE_ZONE_LEFT_OFFSET = 715;
	static final int NATIVE_MUTE_ZONE_RIGHT_OFFSET = 765;
	static final int NATIVE_MUTE_ZONE_TOP = 453;
	static final int NATIVE_MUTE_ZONE_BOTTOM = 503;

	private static final Color STONE_FILL_TRANSLUCENT = new Color(43, 38, 32, 235);
	private static final Color STONE_FILL_OPAQUE = new Color(43, 38, 32);
	private static final Color OUTER_BORDER = new Color(18, 16, 13);
	private static final Color BEVEL_LIGHT = new Color(112, 100, 82);
	private static final Color BEVEL_DARK = new Color(27, 23, 19);
	private static final Color TRACK_BG = new Color(20, 18, 15);
	private static final Color TRACK_BORDER = new Color(68, 60, 49);
	private static final Color FILL_GOLD_TOP = new Color(236, 186, 68);
	private static final Color FILL_GOLD_BOTTOM = new Color(179, 125, 28);
	private static final Color FILL_MUTED_TOP = new Color(122, 110, 95);
	private static final Color FILL_MUTED_BOTTOM = new Color(86, 78, 68);
	private static final Color KNOB_IDLE = new Color(214, 196, 156);
	private static final Color KNOB_ACTIVE = new Color(255, 224, 128);
	private static final Color KNOB_BORDER = new Color(24, 20, 16);
	private static final Color TEXT_GOLD = new Color(255, 208, 64);
	private static final Color TEXT_MUTED = new Color(196, 132, 118);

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
		int pillY = MUTE_BUTTON_Y + (MUTE_BUTTON_SIZE - PILL_HEIGHT) / 2;
		return new Rectangle(pillX, pillY, PILL_WIDTH, PILL_HEIGHT);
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

	static Rectangle getWelcomePillBounds(int canvasWidth, int canvasHeight)
	{
		int x = Math.max(0, canvasWidth - PILL_GAP - PILL_WIDTH);
		int y = Math.max(0, canvasHeight - PILL_GAP - PILL_HEIGHT);
		return new Rectangle(x, y, PILL_WIDTH, PILL_HEIGHT);
	}

	static Rectangle getTrackBounds(int pillWidth, int pillHeight)
	{
		int padX = Math.max(6, Math.round(pillWidth * 0.065f));
		int labelWidth = Math.max(30, Math.round(pillWidth * 0.27f));
		int trackX = padX;
		int trackW = Math.max(24, pillWidth - padX * 2 - labelWidth - 4);
		int trackH = Math.max(6, Math.round(pillHeight * 0.24f));
		int trackY = (pillHeight - trackH) / 2;
		return new Rectangle(trackX, trackY, trackW, trackH);
	}

	static int percentFromLocalX(int localX, int pillWidth)
	{
		Rectangle track = getTrackBounds(pillWidth, PILL_HEIGHT);
		if (track.width <= 0)
		{
			return 0;
		}
		double ratio = (localX - track.x) / (double) track.width;
		double clamped = Math.max(0.0, Math.min(1.0, ratio));
		return (int) Math.round(clamped * 100.0);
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
		boolean translucentBackground)
	{
		if (width <= 4 || height <= 4)
		{
			return;
		}

		Graphics2D g2 = (Graphics2D) g.create();
		try
		{
			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

			int clampedVol = Math.max(0, Math.min(100, volumePercent));
			int arc = 6;

			// Stone plaque background
			g2.setColor(translucentBackground ? STONE_FILL_TRANSLUCENT : STONE_FILL_OPAQUE);
			g2.fillRoundRect(x, y, width - 1, height - 1, arc, arc);

			// Inner bevel (highlight top-left, shadow bottom-right)
			g2.setColor(BEVEL_LIGHT);
			g2.drawLine(x + 2, y + 1, x + width - 3, y + 1);
			g2.drawLine(x + 1, y + 2, x + 1, y + height - 3);
			g2.setColor(BEVEL_DARK);
			g2.drawLine(x + 2, y + height - 2, x + width - 3, y + height - 2);
			g2.drawLine(x + width - 2, y + 2, x + width - 2, y + height - 3);

			// Outer border
			g2.setColor(OUTER_BORDER);
			g2.drawRoundRect(x, y, width - 1, height - 1, arc, arc);

			// Slider track groove
			Rectangle localTrack = getTrackBounds(width, height);
			int tx = x + localTrack.x;
			int ty = y + localTrack.y;
			int tw = localTrack.width;
			int th = localTrack.height;

			g2.setColor(TRACK_BG);
			g2.fillRoundRect(tx, ty, tw, th, 4, 4);

			int fillW = (int) Math.round(tw * (clampedVol / 100.0));
			if (fillW > 0)
			{
				Color top = trackStopped ? FILL_MUTED_TOP : FILL_GOLD_TOP;
				Color bottom = trackStopped ? FILL_MUTED_BOTTOM : FILL_GOLD_BOTTOM;
				g2.setPaint(new GradientPaint(tx, ty, top, tx, ty + th, bottom));
				g2.fillRoundRect(tx, ty, Math.min(tw, fillW), th, 4, 4);
			}

			g2.setColor(TRACK_BORDER);
			g2.drawRoundRect(tx, ty, tw, th, 4, 4);

			// Draggable thumb knob
			int knobW = Math.max(6, Math.round(width * 0.055f));
			int knobH = Math.max(12, Math.round(height * 0.50f));
			int knobCenterX = tx + fillW;
			int knobX = Math.max(tx - 1, Math.min(tx + tw - knobW + 1, knobCenterX - knobW / 2));
			int knobY = y + (height - knobH) / 2;

			g2.setColor((hovered || dragging) ? KNOB_ACTIVE : KNOB_IDLE);
			g2.fillRoundRect(knobX, knobY, knobW, knobH, 3, 3);
			g2.setColor(KNOB_BORDER);
			g2.drawRoundRect(knobX, knobY, knobW, knobH, 3, 3);

			// Percentage / muted text readout
			String label = (trackStopped && clampedVol > 0) ? "Mute" : clampedVol + "%";
			Font baseFont = FontManager.getRunescapeSmallFont();
			float fontSize = Math.max(10f, Math.min(18f, height * 0.48f));
			g2.setFont(baseFont.deriveFont(fontSize));

			FontMetrics fm = g2.getFontMetrics();
			int labelAreaX = tx + tw + 4;
			int labelAreaRight = x + width - Math.max(5, Math.round(width * 0.045f));
			int textW = fm.stringWidth(label);
			int textX = Math.max(labelAreaX, labelAreaRight - textW);
			int textY = y + (height - fm.getHeight()) / 2 + fm.getAscent();

			g2.setColor(Color.BLACK);
			g2.drawString(label, textX + 1, textY + 1);
			g2.setColor((trackStopped && clampedVol > 0) ? TEXT_MUTED : TEXT_GOLD);
			g2.drawString(label, textX, textY);
		}
		finally
		{
			g2.dispose();
		}
	}
}
