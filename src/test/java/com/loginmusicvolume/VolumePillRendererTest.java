package com.loginmusicvolume;

import java.awt.Rectangle;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class VolumePillRendererTest
{
	@Test
	public void testPercentMappingClampsTrackBounds()
	{
		int width = VolumePillRenderer.PILL_WIDTH;
		Rectangle track = VolumePillRenderer.getTrackBounds(width, VolumePillRenderer.PILL_HEIGHT);

		assertEquals(0, VolumePillRenderer.percentFromLocalX(0, width));
		assertEquals(0, VolumePillRenderer.percentFromLocalX(track.x, width));
		assertEquals(50, VolumePillRenderer.percentFromLocalX(track.x + track.width / 2, width));
		assertEquals(100, VolumePillRenderer.percentFromLocalX(track.x + track.width, width));
		assertEquals(100, VolumePillRenderer.percentFromLocalX(width + 40, width));
	}
}
