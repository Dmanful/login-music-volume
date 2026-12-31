package com.loginmusicvolume;

import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class VolumePillRendererTest
{
	@Test
	public void testPercentMappingClampsTrackBoundsAtNativeAndStretchedWidths()
	{
		int width = VolumePillRenderer.PILL_WIDTH;
		Rectangle track = VolumePillRenderer.getTrackBounds(width, VolumePillRenderer.PILL_HEIGHT);

		assertEquals(0, VolumePillRenderer.percentFromLocalX(0, width));
		assertEquals(0, VolumePillRenderer.percentFromLocalX(track.x, width));
		assertEquals(50, VolumePillRenderer.percentFromLocalX(track.x + track.width / 2, width));
		assertEquals(100, VolumePillRenderer.percentFromLocalX(track.x + track.width, width));
		assertEquals(100, VolumePillRenderer.percentFromLocalX(width + 40, width));

		// Stretched width (2x): midpoint of scaled track should still map to 50%
		int stretchedWidth = width * 2;
		int stretchedMidX = (track.x + track.width / 2) * 2;
		assertEquals(50, VolumePillRenderer.percentFromLocalX(stretchedMidX, stretchedWidth));
		assertEquals(100, VolumePillRenderer.percentFromLocalX((track.x + track.width) * 2, stretchedWidth));
	}

	@Test
	public void testRenderProducesOpaqueSlateStoneCenterAndRoundedTransparentCorners()
	{
		BufferedImage out = new BufferedImage(
			VolumePillRenderer.PILL_WIDTH,
			VolumePillRenderer.PILL_HEIGHT,
			BufferedImage.TYPE_INT_ARGB
		);
		Graphics2D g = out.createGraphics();
		try
		{
			VolumePillRenderer.render(
				g,
				0,
				0,
				VolumePillRenderer.PILL_WIDTH,
				VolumePillRenderer.PILL_HEIGHT,
				42,
				false,
				false,
				false,
				true,
				false
			);
		}
		finally
		{
			g.dispose();
		}

		// All four outer corners (including deeper diagonal corner pixels for the rounded radius) should be transparent
		assertEquals(0, out.getRGB(0, 0) >>> 24);
		assertEquals(0, out.getRGB(1, 1) >>> 24);
		assertEquals(0, out.getRGB(VolumePillRenderer.PILL_WIDTH - 1, 0) >>> 24);
		assertEquals(0, out.getRGB(VolumePillRenderer.PILL_WIDTH - 2, 1) >>> 24);
		assertEquals(0, out.getRGB(0, VolumePillRenderer.PILL_HEIGHT - 1) >>> 24);
		assertEquals(0, out.getRGB(1, VolumePillRenderer.PILL_HEIGHT - 2) >>> 24);
		assertEquals(0, out.getRGB(VolumePillRenderer.PILL_WIDTH - 1, VolumePillRenderer.PILL_HEIGHT - 1) >>> 24);
		assertEquals(0, out.getRGB(VolumePillRenderer.PILL_WIDTH - 2, VolumePillRenderer.PILL_HEIGHT - 2) >>> 24);
		// Center interior pixel should be opaque slate stone
		assertEquals(255, out.getRGB(VolumePillRenderer.PILL_WIDTH / 2, VolumePillRenderer.PILL_HEIGHT / 2) >>> 24);
	}
}
