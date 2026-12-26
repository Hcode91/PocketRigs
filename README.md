<div align="center">

<img src="docs/pocketrig/icon.png" width="128" height="128" alt="PocketRig icon: a pocket with a D-pad and two buttons">

# PocketRig

**Your PC games, itch.io finds and DOS classics, running on your Android phone.**

[**Download the latest APK**](https://github.com/Hcode91/PocketRigs/releases) · [What's different](#what-pocketrig-adds) · [Credits](#credits)

</div>

---

PocketRig runs Windows games you own directly on your phone, with no PC and no streaming. It's a personal fork of [GameNative](https://github.com/utkarshdalal/GameNative), which does the heavy lifting, with extra places to get games from and tools to keep them from filling your storage.

It's experimental. Some games run well, some need their settings changed, and some won't run at all.

## What PocketRig adds

- **itch.io:** browse the site inside the app, open the games you own there, and install Windows games straight to your library.
- **IndieGala:** sign in on IndieGala's own page and your freebies and showcase games appear in their own tab, ready to install, update and play. A Bundles button opens your bundles: Steam keys go to Steam's own page for you to confirm, and DRM-free downloads install into the tab. PocketRig checks every freebie file, and refuses a game whose file list was changed after release.
- **DOS games:** a DOS tab with a built-in player (DOSBox Pure). Add a `.zip`, `.exe`, `.iso` or `.cue`, then play with touch controls or a controller. It has three save slots and can resume where you left off.
- **Fast-forward:** run a game at up to 4× speed from the in-game menu. Experimental, and not for online games.
- **Smaller containers:** see what each game's Windows setup takes up, clear caches, move games onto a shared base, and store identical runtime files once.
- **GeForce NOW shortcut:** jump from a game's menu to GeForce NOW with its name copied, ready to search.
- **Web games:** a built-in browser with controls for games that run on a web page.

## What comes from GameNative

- Libraries from Steam, Epic, GOG, Amazon, EA and Ubisoft, plus sign-in for Rockstar games
- Cloud saves for supported stores
- Known-good settings applied automatically
- Controller support and customisable touch controls
- Steam DLC, Workshop and branches

## Install

You need a 64-bit phone with Android 10 or newer.

1. Download the newest `PocketRig-*.apk` from [Releases](https://github.com/Hcode91/PocketRigs/releases).
2. Open it on your phone and allow the install if Android asks.
3. Sign in to a store, or tap **Add game** to use itch.io, DOS or a folder on your phone.

**If you already have GameNative:** the two can't be installed side by side, because PocketRig still uses GameNative's app ID. The Windows files it runs on expect that ID. Uninstalling GameNative also removes its games and saves from your phone, so back up anything that isn't in the cloud first.

## Problems

Please report PocketRig problems [here](https://github.com/Hcode91/PocketRigs/issues), not to the GameNative team, even if the feature came from them. Say which phone, which game and which build number.

GameNative accounts, membership and AI help inside the app are run by GameNative, and its [privacy policy](PrivacyPolicy/README.md) covers them. PocketRig builds don't send usage analytics to GameNative, but some GameNative features do upload data, such as shader caches and FEX code maps. You can turn those off in **Settings**.

## Building

GitHub Actions builds an APK on every push to `master` or a `try/` branch, and publishes it to Releases. The steps are in [`pocketrig-build.yml`](.github/workflows/pocketrig-build.yml).

## Credits

- [GameNative](https://github.com/utkarshdalal/GameNative) by Utkarsh Dalal and contributors. If you like this app, [support them](https://ko-fi.com/gamenative).
- [FreeCarnival](https://github.com/Gustash/FreeCarnival) (GPL-3.0) showed how IndieGala's downloads work, and [Lacro59's Playnite plugin](https://github.com/Lacro59/playnite-indiegala-plugin) (MIT) how to sign in through its website.
- [DOSBox Pure](https://github.com/schellingb/dosbox-pure) and [LibretroDroid](https://github.com/Swordfish90/LibretroDroid) run the DOS games.
- Wine, Proton, Box64, FEX, DXVK, Mesa and the other projects listed in [THIRD_PARTY_NOTICES](THIRD_PARTY_NOTICES).

PocketRig isn't made or endorsed by GameNative, or by any of the stores it connects to.

## License

[GPL 3.0](LICENSE), the same as GameNative.

Only use PocketRig with games you legally own.
