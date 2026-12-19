# Atrium

**An Apple TV style home screen for Chromecast with Google TV.**

Atrium replaces the Google TV home screen with one modelled on Apple TV's, including its Liquid Glass look. You get a top row of your six favorite apps, each showing what's next in it, and Continue Watching across your apps, without Google TV's ads and suggested rows. Your apps stay exactly as they are.

![The Atrium home screen, with Apple TV's Up Next row above a glass row of apps](docs/images/home.jpg)

## The home screen

Move along the top row and each app shows its own row above it, as Apple TV's Top Shelf does: what you're in the middle of in that app, labelled **Up Next**, then what it recommends. Behind it, the screen takes on a soft blur of the program in focus, and the tops of the row below peek in at the bottom edge.

Press **Up** to move into the row. The program in focus shows its title and where you are, or how long it is, and **Select** plays it.

| The top row | In an app's row |
|---|---|
| ![Apple TV's Up Next row above the top row of apps](docs/images/home.jpg) | ![Slow Horses selected in the row, with its episode and time left underneath](docs/images/shelf-row.jpg) |

## Continue Watching

Press **Down** from the top row for one row with what you're in the middle of across your apps, most recent first, with a progress bar on each tile. Series keep their place too: when a new episode of a show you've caught up on comes out, it joins the row marked **New Episode**, and the next episode of a show you're working through says **Next Episode** under it. Select a tile to pick up where you left off. The row updates as soon as an app shares what you've watched: Google TV tells Atrium when an app's list changes, and Atrium reads it then, rather than checking over and over.

Keep a long title selected for a moment to read the rest. Atrium groups duplicate Watch Next entries within each app, keeps the latest progress and tries the app's current playback handler if an update broke its old link. Each streaming app controls where playback resumes.

![Continue Watching under the top row, with The Gorge selected](docs/images/continue-watching.jpg)

Don't want something there? Hold **Select** on it to remove it. It comes back once you watch more of it or a new episode comes out, and the app's own list isn't changed. Focus moves to the next program, or the previous one if you removed the last tile in the row.

![The menu for a program, with Remove from Continue Watching and Open Apple TV](docs/images/program-menu.jpg)

## All your apps

Everything else sits in a grid below, using Apple's six-column layout, over a soft, dark wash of the same colors. Hold **Select** on an app to rearrange it, move it to the top row, put it in a folder, hide it or delete it.

![The grid of apps, with one selected and its name underneath](docs/images/app-grid.jpg)

Held on a tile in the top row, the menu opens just above it, so the row stays in view.

![The menu for an app, opening above the Apple TV tile, with Edit Home Screen selected](docs/images/app-menu.jpg)

## Control Center

Hold **Home**, or press **Up** to reach the clock and then **Select**. Glass tiles float over whatever's on screen, with Sleep, Wi-Fi, Screen Saver, Sound, a Sleep Timer, Search and Accessibility. Sound, Wi-Fi and the Sleep Timer open their own glass panels. Tabs along the top work as on Apple TV: **Left** and **Right** move between them, and when music or a podcast is playing in any app that shares it, like Spotify, or was paused in the last 10 minutes, a Now Playing tab appears with its timeline and controls, and selecting the song opens that app. Small icons by the clock show when there's no internet, a Sleep Timer is running, something is playing, or headphones are connected.

![Control Center over the home screen, with the time and tabs along the top](docs/images/control-center.jpg)

## Screen saver

Atrium leaves this to Google TV. When the TV sits idle, Google TV's own Ambient mode starts, as it does over any app, showing whatever you've picked in Google TV's settings. The Screen Saver tile in Control Center starts it straight away.

## Settings

Organized like Apple TV's: a short list of topics, each opening its own page, with a large picture and an explanation beside the row you're on. Choose a wallpaper from seven gradients or your own photos, and control the clock, click sounds and hidden apps.

For fewer visual effects, turn on **Settings → System → Performance → Performance Mode**. This keeps artwork, recommendations and focus animations, with a steady background and a simpler dock. It starts off.

![The Settings screen with Wallpaper selected](docs/images/settings.jpg)

## Using the remote

| Button | What it does |
|---|---|
| **Select** | Open what's selected |
| **Hold Select** | Show options for that app or program |
| **Up** on the top row | Move into that app's row of programs |
| **Down** from the top row | Go to Continue Watching and your apps |
| **Back** | Return to the top row |
| **Home** | Go to Atrium, or back to the first app if you're already there |
| **Double-press Home** | Switch apps. Choose a recent app or a shortcut with Left and Right, then Select. |
| **Hold Home** | Open Control Center |

The **Home** actions need the optional Home Button service. Without it, Home goes to Google TV, and you open Atrium from your apps list.

## Good to know

- **Devices:** it's been tested on a Chromecast with Google TV (2020) running Android 14. It only runs on Android TV and Google TV devices, and other models are untested.
- **Apps' rows:** the programs come from what each app shares with Google TV, so some show more than others. Netflix, for example, shares only what you're watching. New and next episodes likewise show up only from apps that share them.
- **Home button:** Google TV can't change its default home screen, so Atrium brings itself to the front instead. You may see a brief flash of Google TV, especially when the TV wakes up.
- **Glass:** it's a lookalike built for the Chromecast's modest graphics chip, not Apple's real-time Liquid Glass.
- **Sleep:** Sleep and the Sleep Timer need the Home Button service.
- **Volume:** the remote sets the TV's volume directly, and an app can't reach it over HDMI, so the Sound panel only has volume buttons for headphones.
- **Wi-Fi:** the panel shows the connection's status, signal and IP address. Showing the network's name would need the location permission, and changing networks opens Android's settings.
- **Now Playing:** this is off until you turn on "Atrium Now Playing" under Notification Access, which Atrium's Settings links to. Android asks for that access to share what's playing, and Atrium doesn't read your notifications.

## Get started

Installing takes a computer on the same Wi-Fi as your TV, and nothing about Google TV is removed, so you can go back at any time. See [install and development](docs/INSTALL.md).

---

Atrium is an independent project, not made by or affiliated with Apple or Google. Screenshots are from a real Chromecast. Artwork comes from the Apple TV app and belongs to its owners, and app logos belong to their companies.
