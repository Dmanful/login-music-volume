package com.loginmusicvolume;

import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

public class LoginMusicVolumePluginTest
{
	@SuppressWarnings("unchecked")
	public static void main(String[] args) throws Exception
	{
		ExternalPluginManager.loadBuiltin(LoginMusicVolumePlugin.class);
		RuneLite.main(args);
	}
}
