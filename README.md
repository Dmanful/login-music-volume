# Login Music Volume

Controls the Old School RuneScape login screen music volume directly inside RuneLite using the client's built-in audio API, without modifying system volume or relying on external tools.

## Features

- **On-Screen Login Volume Slider**: Displays an OSRS-styled volume bar immediately to the left of the login screen mute button. Click or drag to adjust volume (`0%` - `100%`) in real time.
- **Mouse Wheel Support**: Scroll your mouse wheel over either the native login screen mute button or the volume bar to adjust volume (`5%` per step, or `1%` while holding `Shift`).
- **Automatic In-Game Restoration**: Uses RuneLite's `client.setMusicVolume(...)` API so your saved in-game music volume preference is never overwritten and is automatically restored as soon as you enter the game.
- **Welcome Screen Option**: Optionally keeps the login volume active while the "Click here to play" welcome screen is open, with a matching slider overlay in the bottom-right corner.

## Configuration

- **Login volume (%)**: Target music volume while on the login screen (`0%` - `100%`, default `20%`).
- **Login screen overlay**: Choose whether the slider next to the mute button is shown `Always`, `On hover`, or `Hidden`.
- **Scroll wheel on mute button**: Enable or disable mouse wheel volume adjustment over the mute button and slider.
- **Keep volume on welcome screen**: Keep login music volume active until you close the "Click here to play" screen.
- **Show welcome screen overlay**: Show the volume slider on the "Click here to play" screen.
