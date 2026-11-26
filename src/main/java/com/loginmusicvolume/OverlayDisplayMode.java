package com.loginmusicvolume;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum OverlayDisplayMode
{
	ALWAYS("Always"),
	HOVER("On hover"),
	HIDDEN("Hidden");

	private final String displayName;

	@Override
	public String toString()
	{
		return displayName;
	}
}
