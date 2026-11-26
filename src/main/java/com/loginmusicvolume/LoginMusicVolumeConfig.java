package com.loginmusicvolume;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.Range;
import net.runelite.client.config.Units;

@ConfigGroup(LoginMusicVolumeConfig.GROUP)
public interface LoginMusicVolumeConfig extends Config
{
	String GROUP = "loginmusicvolume";
	String VOLUME_KEY = "loginVolumePercent";
	String OVERLAY_DISPLAY_MODE_KEY = "overlayDisplayMode";
	String SCROLL_WHEEL_KEY = "scrollWheelControl";
	String KEEP_ON_WELCOME_KEY = "keepVolumeOnWelcomeScreen";
	String SHOW_WELCOME_OVERLAY_KEY = "showWelcomeOverlay";

	@Range(min = 0, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(
		keyName = VOLUME_KEY,
		name = "Login volume",
		description = "Music volume while on the login screen",
		position = 1
	)
	default int loginVolumePercent()
	{
		return 20;
	}

	@ConfigItem(
		keyName = OVERLAY_DISPLAY_MODE_KEY,
		name = "Login screen overlay",
		description = "When to show the volume slider next to the login screen mute button",
		position = 2
	)
	default OverlayDisplayMode overlayDisplayMode()
	{
		return OverlayDisplayMode.ALWAYS;
	}

	@ConfigItem(
		keyName = SCROLL_WHEEL_KEY,
		name = "Scroll wheel on mute button",
		description = "Adjust login music volume by scrolling the mouse wheel over the mute button or slider",
		position = 3
	)
	default boolean scrollWheelControl()
	{
		return true;
	}

	@ConfigItem(
		keyName = KEEP_ON_WELCOME_KEY,
		name = "Keep volume on welcome screen",
		description = "Keep login music volume active until you close the 'Click here to play' screen",
		position = 4
	)
	default boolean keepVolumeOnWelcomeScreen()
	{
		return true;
	}

	@ConfigItem(
		keyName = SHOW_WELCOME_OVERLAY_KEY,
		name = "Show welcome screen overlay",
		description = "Show the volume slider on the 'Click here to play' screen",
		position = 5
	)
	default boolean showWelcomeOverlay()
	{
		return true;
	}
}
