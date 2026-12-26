//! PocketRig's Battle.net downloader: installs and updates games from Blizzard's own servers.
//!
//! Taken from DroidDeck (https://github.com/Droid-Deck/DroidDeck, GPL-3.0-or-later), whose Battle.net
//! work is by @xXJSONDeruloXx and @kayakyakr; the fetch core is derived from WinNative's
//! wn-steam-client (GPL-3.0-or-later). Only the parts Battle.net needs are here.

#![allow(clippy::missing_safety_doc, clippy::result_large_err, dead_code)]

pub mod battlenet;
pub mod fetch_core;
pub mod fetch_tuning;
pub mod md5_small;
pub mod priority;
pub mod support;
