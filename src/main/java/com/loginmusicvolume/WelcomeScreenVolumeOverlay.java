package com.loginmusicvolume;

import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

/**
 * Native RuneLite overlay rendered on the "Click here to play" welcome screen.
 */
class WelcomeScreenVolumeOverlay extends Overlay
{
	private final Client client;
	private final LoginMusicVolumePlugin plugin;

	@Inject
	WelcomeScreenVolumeOverlay(Client client, LoginMusicVolumePlugin plugin)
	{
		this.client = client;
		this.plugin = plugin;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ALWAYS_ON_TOP);
		setPriority(Overlay.PRIORITY_HIGH);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		if (!plugin.isWelcomeOverlayVisible())
		{
			return null;
		}

		Rectangle bounds = VolumePillRenderer.getWelcomePillBounds(
			client.getCanvasWidth(),
			client.getCanvasHeight()
		);

		VolumePillRenderer.render(
			graphics,
			bounds.x,
			bounds.y,
			bounds.width,
			bounds.height,
			plugin.getCurrentVolumePercent(),
			plugin.isWelcomeOverlayHovered(),
			plugin.isWelcomeOverlayDragging(),
			false,
			true
		);

		return bounds.getSize();
	}
}
