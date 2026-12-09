# Changelog

All notable changes to PaperPlay are listed here, newest first. Each stable release adds its section automatically.

## [1.29.0] - 2026-12-09

### Added
- Hide repeats in the app from the duplicates page ([`3db5b38`](https://github.com/maxcodl/PaperPlay/commit/3db5b38e3a735040180f7cd7d354c0677e453d82))
- Start without Telegram and play the music folders ([`e9684f5`](https://github.com/maxcodl/PaperPlay/commit/e9684f56e66d724d018388d7e2110b600a041bfd))
- Offline mode shows and plays only songs on this device ([`ef9c863`](https://github.com/maxcodl/PaperPlay/commit/ef9c863339a547a00de5172fd1b0a00777f990ec))
- Songs in music folders join the library and play from the file ([`eafdfb9`](https://github.com/maxcodl/PaperPlay/commit/eafdfb96471b2c9dd3ebd588971a9c01e261e6a4))
- Concentric corners for parts inset in rounded shapes ([`7e820e8`](https://github.com/maxcodl/PaperPlay/commit/7e820e866a655bf9107c739baa8cf5acb48e0d6f))
- Find metadata shows each result's cover ([`db697b9`](https://github.com/maxcodl/PaperPlay/commit/db697b9c98a9090fe909e101125bab6fc250e969))
- Handle missing audio engines gracefully with clear error state and UI ([`7ae7db9`](https://github.com/maxcodl/PaperPlay/commit/7ae7db90d0b1246eb13c8f8b3d81d0bf507ae9f6))
- Support Linux libvlc.so.5 discovery and distro plugin paths ([`2493732`](https://github.com/maxcodl/PaperPlay/commit/2493732899ea5bc77ac573690ffe0b35b6a36a64))
- Support Linux libmpv.so.2 discovery and enforce LC_NUMERIC=C ([`8826ea4`](https://github.com/maxcodl/PaperPlay/commit/8826ea45eb98f8c8bee91de6bbdbc40a94ad950d))
- Add DesktopHost seam, Windows lint test, and --selftest ([`60ff048`](https://github.com/maxcodl/PaperPlay/commit/60ff048c634120a30e1e6f58036555c587acf2a3))
- Add platformLinux leaf module and OutputBackend seam ([`42f0fa2`](https://github.com/maxcodl/PaperPlay/commit/42f0fa2cf1d49aab75f4e0c34a14abeea8beea4a))
- Music behind the Rewind story, your top songs or a calm pad, with a choice on the Rewind page ([`1994f8d`](https://github.com/maxcodl/PaperPlay/commit/1994f8d50ec14763cac1942467d10cdc66b2da81))
- Player can lend itself for a private play and give the queue back as it was ([`69cde0f`](https://github.com/maxcodl/PaperPlay/commit/69cde0f4c1ca30a7c3b69c37e7a9c3aacb6a9e2f))
- Rewind opens from Listening statistics instead of Profile ([`56f1075`](https://github.com/maxcodl/PaperPlay/commit/56f1075525db1b210ed77b588d220ead2222e16a))
- Rewind in Material 3 Expressive shapes and spring motion, new months chart, bars at the top, Done on the last slide ([`e30f24c`](https://github.com/maxcodl/PaperPlay/commit/e30f24c6b2ec6f3ea62143270ba9d3c68a8deece))
- Rewind paper grain, halftone in place of the sun, softer motion ([`5397c9a`](https://github.com/maxcodl/PaperPlay/commit/5397c9a856d83979bfa8529afccb6cfae299eb5d))
- Rewind card on Home ([`8e32238`](https://github.com/maxcodl/PaperPlay/commit/8e32238179ae6ec52992a97f2b04ba8fc11b2c5a))
- Rewind switch that turns itself on each December ([`38a4370`](https://github.com/maxcodl/PaperPlay/commit/38a4370245c4290596e0bb80f324d2671b14f845))
- Share Rewind slides, paper backgrounds and motion ([`0022b40`](https://github.com/maxcodl/PaperPlay/commit/0022b40be22d69cf9cfe3831ec84a24f603a8ec3))
- Rewind as a full-screen story in a paper style ([`b9382a8`](https://github.com/maxcodl/PaperPlay/commit/b9382a87c955cd48482bc0176c2db15e71175fff))
- Rewind keeps the minutes of each listening day ([`aa6dad7`](https://github.com/maxcodl/PaperPlay/commit/aa6dad70764a9b04519c2020cbaf252f16e8d05c))
- Cleaner song info pages with channel and bot ([`cdf6d72`](https://github.com/maxcodl/PaperPlay/commit/cdf6d724901323712137a80700fca3c035f91cd6))
- Tap the artist in the player to open their page ([`f1c7fb0`](https://github.com/maxcodl/PaperPlay/commit/f1c7fb0692a4a59a702a1c6c9d76dd0df4ca6f07))
- Telegram rate limit status counts down ([`c627012`](https://github.com/maxcodl/PaperPlay/commit/c62701268698d80f538e0fcc063f30559c0c659c))
- Find metadata sets the cover of the whole album ([`2d8c687`](https://github.com/maxcodl/PaperPlay/commit/2d8c687890387f0c788ce5802ef923f3dacd2ccc))

### Fixed
- Repeat one test polls the replay instead of waiting for a state that need not change ([`810b11a`](https://github.com/maxcodl/PaperPlay/commit/810b11a998f29a773f2e888bfc947fa9254c76f9))
- Even out loudness on the phone levels each song in the engine ([`5785377`](https://github.com/maxcodl/PaperPlay/commit/57853770fd1ec3dcb5054e04419538e1d649c5ce))
- An album shows the cover its songs share; Change cover can set the whole album ([`6bca464`](https://github.com/maxcodl/PaperPlay/commit/6bca464ec7604bdc2908e8e7de56da3b9c4e2386))
- Linux deb packaging drops the empty homepage line before adding fields ([`99707aa`](https://github.com/maxcodl/PaperPlay/commit/99707aa4be0516ebbdef0aed98d29f7531770193))
- A shared Rewind picture opens in the file manager on Linux too, not only in Explorer ([`bd2c0ce`](https://github.com/maxcodl/PaperPlay/commit/bd2c0ce18bb2dfb35d5ff913e11095d5b1cf91d1))
- Backfill gate test waits for the last row instead of racing its write ([`4c08072`](https://github.com/maxcodl/PaperPlay/commit/4c080726bd84eef8035d086d5539ab6b65383035))
- A visual read stamped by a test's fake clock no longer counts as wanted on a freshly started machine ([`f63e43e`](https://github.com/maxcodl/PaperPlay/commit/f63e43e16ae53e76b097fd753c319bbe7689fa53))
- Mpv tap test reads silence into an empty array, not the beat left from before ([`0e981ea`](https://github.com/maxcodl/PaperPlay/commit/0e981ea77eb58bc068a5a692da90305db338bb6e))
- Linux loads libvlc without vlcj's search of every folder, which ran for minutes without VLC ([`c229a0e`](https://github.com/maxcodl/PaperPlay/commit/c229a0ed90ee6ddc58eebc5a188da20e1f594c39))
- Linux CI installs numpy for the audio reference test and prints threads if the tests hang ([`db5a3ac`](https://github.com/maxcodl/PaperPlay/commit/db5a3ac33698e31bc7aa33d602e4f084773ae722))
- Catch Throwable in UserSession.open and return plain TdError ([`93e99b4`](https://github.com/maxcodl/PaperPlay/commit/93e99b497c4723b7160d4bbc895c87f54d180d8c))
- A song chosen while the player is lent ends the loan and keeps playing ([`f02a771`](https://github.com/maxcodl/PaperPlay/commit/f02a771c8f4fd9b1534a6d1cccca43bdd27592fd))
- Rewind albums and artists get a cover from any of their songs, not only the top ten ([`05a0450`](https://github.com/maxcodl/PaperPlay/commit/05a045011c0358b48c65ab4f56bc880facee44ff))
- Rewind grain drawn once as a texture, not every frame ([`eb7b194`](https://github.com/maxcodl/PaperPlay/commit/eb7b1949a518f4b58f41ce9741410c4e958de720))
- Look for updates at most once an hour, not once a day ([`0f1d255`](https://github.com/maxcodl/PaperPlay/commit/0f1d2552697cee305ca486373c2dd27f5d459c8c))
- Rewind story hides the status and navigation bars ([`5f59ff6`](https://github.com/maxcodl/PaperPlay/commit/5f59ff6d2e120df99f1c7f5bc255c22a66ddf4c9))
- Rewind story covers the whole screen, edge to edge ([`b3042c6`](https://github.com/maxcodl/PaperPlay/commit/b3042c6653508042efed6aceb40eff557c5d73e9))
- Chosen and synced covers are written by writeCoverFile ([`1234106`](https://github.com/maxcodl/PaperPlay/commit/1234106573faafff0e92d734d65b2b948d793db5))
- Media notification shows edited title, artist and cover ([`8515bbc`](https://github.com/maxcodl/PaperPlay/commit/8515bbc905a2d668e1fe1d9e25fac72d64cae429))
- MusicBrainz pick in Find metadata saves the large cover ([`8184d9c`](https://github.com/maxcodl/PaperPlay/commit/8184d9c9d607b876ac4c286af83a0100354a9ee4))
- Find metadata shows every result in full ([`b856dfc`](https://github.com/maxcodl/PaperPlay/commit/b856dfcea8fe3ce6cc9b0387cc1f94c4d10e6fb2))

### Other changes
- Hover cards, magnetic play button, expanding play and shuffle buttons, drag to reorder playlist songs ([`fd46fad`](https://github.com/maxcodl/PaperPlay/commit/fd46fad9ca539790990050f9a9543ceac7635f7b))
- Windows: create the tray icon again (the host overrode the old tray function) ([`502edea`](https://github.com/maxcodl/PaperPlay/commit/502edeafe866645b56301136bc4add2179f71c21))
- Undo toasts show a line that runs out with the time left ([`309999f`](https://github.com/maxcodl/PaperPlay/commit/309999f9e3a28b5a15d7b7d1e53ad78a1f9bf01a))
- Mark the press spring as allowed raw motion so the motion lint test passes ([`bec61d1`](https://github.com/maxcodl/PaperPlay/commit/bec61d17303af65200f80c4af30b664620e03c97))
- Remove empty refresh workflow file ([`641bbac`](https://github.com/maxcodl/PaperPlay/commit/641bbacc0504e37f6fd68dc82466cab6910db1d4))
- Add refresh workflow file ([`e034d1e`](https://github.com/maxcodl/PaperPlay/commit/e034d1ed1506e35bd813d7c9cd401c2f77aab69e))
- Buttons and rows shrink a little while pressed ([`9ecd016`](https://github.com/maxcodl/PaperPlay/commit/9ecd0169f2e2529f5ac88b8639d08baef0361102))
- Landscape Home: greeting beside the Rewind card, three tile columns ([`b907707`](https://github.com/maxcodl/PaperPlay/commit/b907707a268497aa66d65830db28696b1bdc5a60))
- Landscape: toasts smaller and on the right ([`5ca6ee3`](https://github.com/maxcodl/PaperPlay/commit/5ca6ee30b48bb4cc0564d65d9f6c800298cec7c0))
- Landscape: mini player centred with equal side margins, toasts clear of the rail ([`1c3d9db`](https://github.com/maxcodl/PaperPlay/commit/1c3d9db5d6319e6bc4a11859421b594b43f832d6))
- Landscape: mini player centred on the screen, rail labels fit ([`c92133e`](https://github.com/maxcodl/PaperPlay/commit/c92133e54432b4aef37c1db8c0c93865db22cba1))
- Landscape: smaller centred mini player, slimmer rail, player keeps clear of cutout ([`6491342`](https://github.com/maxcodl/PaperPlay/commit/6491342269afe4ef149605d11a9385d4a188a8d5))
- Landscape: tabs move to a side rail, cutout and side bars kept clear ([`2554366`](https://github.com/maxcodl/PaperPlay/commit/2554366d717e3e22fd7bde0f4347828d86249f56))
- Offline mode switch on the Profile page ([`f61f455`](https://github.com/maxcodl/PaperPlay/commit/f61f4555cdf4ef265389f393083a550aef707717))
- Clear cache also removes leftover songs in extra bot folders ([`e30313f`](https://github.com/maxcodl/PaperPlay/commit/e30313f1215a67357d7be06636ef7c3d977231ab))
- Fix Linux CI build job, ProGuard SLF4J keep rule, and artifact verifier ([`ae66080`](https://github.com/maxcodl/PaperPlay/commit/ae6608095177bd93e6ba307c107be53d38797ded))
- Update CHECKLIST for verified Linux tray and MPRIS ([`591954b`](https://github.com/maxcodl/PaperPlay/commit/591954b596873ee44d2a522854da2eb1ebba108a))
- Fix desktop top-bar Now playing toggle overlap and narrow PlayerBar layout ([`ee0852e`](https://github.com/maxcodl/PaperPlay/commit/ee0852e6b958f58629584c24a11ef59593af377e))
- Fix Linux MPRIS Properties.Get marshalling, app-level lifecycle, and volume sync ([`c41539a`](https://github.com/maxcodl/PaperPlay/commit/c41539a4764cec4079c14302920ae472e3205b6a))
- Fix Linux tray SNI/DBusMenu marshalling and jlink jdk.security.auth module ([`1f282ad`](https://github.com/maxcodl/PaperPlay/commit/1f282adb279300279d2c54b1e249875a226b1034))
- Bundle Linux libtdjson.so from @prebuilt-tdlib/linux-x64-glibc 1.8.70 ([`adcc376`](https://github.com/maxcodl/PaperPlay/commit/adcc376f84e6a1f7ec42bf0212138b4f0135d4a2))
- Add Linux packaging, CI verification, and updated docs ([`ba5ea62`](https://github.com/maxcodl/PaperPlay/commit/ba5ea6285d2aaa302543d7ff927263a047642f82))
- Add Linux SNI tray, autostart, portal/zenity dialogs, DnD uri-list, and LAN filtering ([`51ff339`](https://github.com/maxcodl/PaperPlay/commit/51ff339801ad12f150b4e7ce29238b0e1f2d0905))
- Add Linux MPRIS v2 media controls and freedesktop Notifications ([`6bcd3b7`](https://github.com/maxcodl/PaperPlay/commit/6bcd3b7a296a9dde4e08adfc429b6fc7e7a831d1))
- Add Linux output backend, direct ALSA bit-perfect, and SystemVolume ([`29d27dd`](https://github.com/maxcodl/PaperPlay/commit/29d27dd5339fb8c27a670011c3bb0dc98ab350f8))
- Add Linux TDLib build script, per-OS native staging, and provenance ([`1de9c81`](https://github.com/maxcodl/PaperPlay/commit/1de9c814cae83c64d3228242e9da5acd2f84265c))
- Update README and CHECKLIST for Linux XDG paths and Secret Service ([`cb6eecc`](https://github.com/maxcodl/PaperPlay/commit/cb6eecc3c2b7548fbb30eb048e788519e5f678ed))
- Add Linux Secret Service store with 0600 fallback and Settings notice ([`0232b12`](https://github.com/maxcodl/PaperPlay/commit/0232b12525317e9249561073e02f2caa609606f5))
- Add LinuxDbus session-bus wrapper using dbus-java 5.2.2 ([`638814c`](https://github.com/maxcodl/PaperPlay/commit/638814ccf9cfb6d97ee34a3aef2aabdfabdab7b0))
- Add safe XDG copy-and-verify migration and one-time notice ([`2934a44`](https://github.com/maxcodl/PaperPlay/commit/2934a4403cf573e8a4b2c88437aee11eb0c846d1))
- Add Linux XDG paths and POSIX 0700/0600 permissions ([`a6003d2`](https://github.com/maxcodl/PaperPlay/commit/a6003d293c344837c7b54c54e64dfa4716fbad89))
- Rewind card on the phone Profile ([`934098b`](https://github.com/maxcodl/PaperPlay/commit/934098b6d8ebd883526dc21aed8812ac4b06ee76))
- Rewind: a year of listening from every device ([`71581b3`](https://github.com/maxcodl/PaperPlay/commit/71581b3c02fea2e39b99720123ea44f9aeec6b01))

### Maintenance
- Remove stale Unreleased changelog sections ([`cf1275f`](https://github.com/maxcodl/PaperPlay/commit/cf1275f70b6cfce35b501eb297342640cb86dbdb))
- Update CHECKLIST for Linux desktop launch and playback seam ([`977f78e`](https://github.com/maxcodl/PaperPlay/commit/977f78e93bfe06a3f58f23f84631539933d4d062))
- Checklist for Rewind share, backgrounds and Home card ([`e2ad8df`](https://github.com/maxcodl/PaperPlay/commit/e2ad8df61e74d3bb14a53de967784206dc48f768))

**Full changes:** [v1.28.2...v1.29.0](https://github.com/maxcodl/PaperPlay/compare/v1.28.2...v1.29.0)

## [1.28.2] - 2026-12-04

### Other changes
- Index sync in eight parts, phone leaves big Telegram files to a linked PC, more startup work waits 20 s, music waves ignore broken values ([`8f9a6fa`](https://github.com/maxcodl/PaperPlay/commit/8f9a6fab35f2c8d47552688ab74401e7166f39aa))
- Visualizer decoder reads the finished song file instead of competing with the player for the download ([`2fd4bdb`](https://github.com/maxcodl/PaperPlay/commit/2fd4bdb95b395b766e27aa3f7f84c65b55d7e7b5))
- Visualizer decoder learns how late a streamed song answers a jump and lands ahead by that ([`95aca60`](https://github.com/maxcodl/PaperPlay/commit/95aca60e1d1c47613ea4a285fad225cb4d307fc9))
- Visualizer decoder loads ahead and starts from the current position; index songs sync through the sync channel, no more index backup to the account ([`56bfb17`](https://github.com/maxcodl/PaperPlay/commit/56bfb1776f67357ed4211e4a86670a0e42a35050))
- Mpv is the default PC engine, shuffle shows a dot when on, one Play there / Play here button per device, sync starts 20 s after opening, covers and chats upload less often ([`8196956`](https://github.com/maxcodl/PaperPlay/commit/81969563e7017dcc872d7d9ca5b724505f4ff23e))
- Chats sync file changes only when a chat is added or removed ([`f4e2138`](https://github.com/maxcodl/PaperPlay/commit/f4e2138765626a4c0102612c09c0219958b48ab8))
- Stop Telegram sync re-uploading covers and chats in a loop; remove now playing from device rows ([`25f9406`](https://github.com/maxcodl/PaperPlay/commit/25f9406caa17c820303b0a204c44965a5c08fbc1))
- Simpler Connection page: one device list, Add a device box, Advanced fold, two columns on PC ([`8ad8a95`](https://github.com/maxcodl/PaperPlay/commit/8ad8a95f8657440208aada0558cc4dd0ecaf2dd4))
- Unpairing on one device unpairs the other too ([`def523c`](https://github.com/maxcodl/PaperPlay/commit/def523c03e933a171b574ab41fbf2b239947acc0))
- Telegram sync: hand-chosen covers, indexed chat list, index switches ([`1a65c6f`](https://github.com/maxcodl/PaperPlay/commit/1a65c6f9258cf31958bb589585b584cca809d4d0))
- Pair by QR code (works with the paired-only lock); clearer lock error ([`32dd64c`](https://github.com/maxcodl/PaperPlay/commit/32dd64c51d5a1181eeae21ca31a66726ead42034))

**Full changes:** [v1.28.1...v1.28.2](https://github.com/maxcodl/PaperPlay/compare/v1.28.1...v1.28.2)

## [1.28.1] - 2026-12-02

### Fixed
- Next pressed on PC for another device shows the new song at once ([`ed171a9`](https://github.com/maxcodl/PaperPlay/commit/ed171a9553e8ab127576d206d2785572e878833d))
- A failed TDLib version check no longer breaks every sync upload ([`a0888c0`](https://github.com/maxcodl/PaperPlay/commit/a0888c0e51c1010ae629d1ea95e6d827e1b62963))

**Full changes:** [v1.28.0...v1.28.1](https://github.com/maxcodl/PaperPlay/compare/v1.28.0...v1.28.1)

## [1.28.0] - 2026-12-02

### Added
- Crossfade between songs ([`faf719e`](https://github.com/maxcodl/PaperPlay/commit/faf719e20680ca8336346a73f32dc32470ca247f))

### Fixed
- Bot sync posts a fresh copy when replacing a file fails ([`c95f18e`](https://github.com/maxcodl/PaperPlay/commit/c95f18e75fd0aacee27692ff3eaf713ad46e18ba))
- Crossfade plays the next song on the other player with no second copy of the old one, and a skip on PC stops the old song at once ([`ef6697a`](https://github.com/maxcodl/PaperPlay/commit/ef6697a03f2138c5ef8eb9751f500d0bde19c707))
- Skipping a song changes it at once, with no blend of the old one ([`5445c3f`](https://github.com/maxcodl/PaperPlay/commit/5445c3f64dfe6c50872150982888ac97410c160f))
- Bot sync retries a refused file swap, shows the real error and says connecting at start ([`d5f7212`](https://github.com/maxcodl/PaperPlay/commit/d5f721210b9485e9eabc95277b89b9bf4b8d88f4))
- The sync cloud opens the Telegram sync page ([`9de4bc6`](https://github.com/maxcodl/PaperPlay/commit/9de4bc60fc8dc4f2cf5c08819feb89e2affd6d1b))
- PC window can be dragged by its top bar again ([`990d377`](https://github.com/maxcodl/PaperPlay/commit/990d3779f1313a7c57d77bfaa1d36e8e90684395))
- Bot sync reads back its own files, so it replaces them instead of posting new ones ([`0f32cc5`](https://github.com/maxcodl/PaperPlay/commit/0f32cc5920c626b73e66c5b5e771c21c90215802))
- Sync page says whether it is connected, top bar tooltips open below so they stop blinking ([`eff5026`](https://github.com/maxcodl/PaperPlay/commit/eff5026e61715bd590768487262884616cd7536e))
- Bot sync finds a channel the bot has not heard from yet ([`3d5bc76`](https://github.com/maxcodl/PaperPlay/commit/3d5bc766c7505a9ac670098a34eb7fe6dabe946f))

**Full changes:** [v1.27.1...v1.28.0](https://github.com/maxcodl/PaperPlay/compare/v1.27.1...v1.28.0)

## [1.27.1] - 2026-12-02

### Fixed
- Devices and background page uses cards like the other settings pages ([`2d5237a`](https://github.com/maxcodl/PaperPlay/commit/2d5237a98122310fd8e344cdf5e433e66e9b89f0))

**Full changes:** [v1.27.0...v1.27.1](https://github.com/maxcodl/PaperPlay/compare/v1.27.0...v1.27.1)

## [1.27.0] - 2026-12-02

### Added
- Telegram sync carries the look and listening settings ([`fdfea4d`](https://github.com/maxcodl/PaperPlay/commit/fdfea4db0dc51ae5c88e289a8c6e00820ac6c98e))
- Telegram sync carries the phone's sound data to the other devices ([`ddd7390`](https://github.com/maxcodl/PaperPlay/commit/ddd739017171cbe66e6d813a8d0c669299b24968))
- Telegram sync carries listening time in its own file ([`37506b1`](https://github.com/maxcodl/PaperPlay/commit/37506b1b73b677657d5c4d6a895c926216a2b00b))
- Telegram sync works across app versions with the same data format ([`9bfdbbe`](https://github.com/maxcodl/PaperPlay/commit/9bfdbbe4158ecc5d51c42a90a589cb67999ec0f5))
- Sync status in the top bar and messages when another device's changes arrive ([`a864d70`](https://github.com/maxcodl/PaperPlay/commit/a864d70a42ea2dfe78f5a7ddf2b79991922eae28))
- Make any extra bot the main bot without logging in again ([`f914d7c`](https://github.com/maxcodl/PaperPlay/commit/f914d7c60b42c15f41d0393f12fdaec4e099365b))
- Telegram sync names the bot and says how to give it the channel ([`fb59c54`](https://github.com/maxcodl/PaperPlay/commit/fb59c5437a12943ab841bd59351e47775f90018f))
- Telegram sync can run on the bot alone ([`b3faab2`](https://github.com/maxcodl/PaperPlay/commit/b3faab23bc94de85965fdc4826f888db3e792a1e))
- Immersive desktop title bar ([`593c5d1`](https://github.com/maxcodl/PaperPlay/commit/593c5d142fff4b7aa2da6f52b79d51f6307e428f))
- Telegram sync settings page ([`406c138`](https://github.com/maxcodl/PaperPlay/commit/406c138e9b5b799d3945e0ea76b9bc17f8ca9b1a))
- Telegram sync engine with deletion guard ([`9bb4ca2`](https://github.com/maxcodl/PaperPlay/commit/9bb4ca2e0d6d23836f7a5f18a7bf855d089e4a5a))
- Telegram sync file format and channel transport ([`f520958`](https://github.com/maxcodl/PaperPlay/commit/f520958a47df0c802d13aa5c161fa98364148d9c))

### Fixed
- Linked devices stop draining the battery overnight ([`3f65218`](https://github.com/maxcodl/PaperPlay/commit/3f6521835449b136ca2c742cfe2e4e516d726d7d))
- Sync message names the problem, main bot card refreshes after a swap ([`b3109ec`](https://github.com/maxcodl/PaperPlay/commit/b3109ec7aff67b96cef6444c9a47c916078dd3e6))
- Find the sync channel searches the server, not only the local chat list ([`e01c468`](https://github.com/maxcodl/PaperPlay/commit/e01c4685c16d4375cdb6504e0f1679b0e2cb4a98))
- PC package keeps the VLC packetizers so the music visual can decode FLAC, MP3 and AAC ([`264c2ac`](https://github.com/maxcodl/PaperPlay/commit/264c2ac8646063dedc362d5cf652ed16df772b93))

### Maintenance
- Telegram sync design note ([`d4d72a1`](https://github.com/maxcodl/PaperPlay/commit/d4d72a10c0c6162fe992448eb0c3e2b9bda2d63c))

**Full changes:** [v1.26.1...v1.27.0](https://github.com/maxcodl/PaperPlay/compare/v1.26.1...v1.27.0)

## [1.26.1] - 2026-12-01

### Fixed
- Song info left refreshes during the lyrics scan and says when it runs ([`43c1c62`](https://github.com/maxcodl/PaperPlay/commit/43c1c6218ad5fac2ce431d1428b60d0ecd4c1ba9))

**Full changes:** [v1.26.0...v1.26.1](https://github.com/maxcodl/PaperPlay/compare/v1.26.0...v1.26.1)

## [1.26.0] - 2026-12-01

### Added
- Song language from lyrics, PC sound matching, lyrics and language in Song info left ([`0c732d1`](https://github.com/maxcodl/PaperPlay/commit/0c732d11fb747cb8aab9fe47a291c3b2481b33bc))

### Maintenance
- Song language, sound matching and Song info left filters ([`93778a9`](https://github.com/maxcodl/PaperPlay/commit/93778a9c0446828e1da9e6febda182a92396782f))

**Full changes:** [v1.25.1...v1.26.0](https://github.com/maxcodl/PaperPlay/compare/v1.25.1...v1.26.0)

## [1.25.1] - 2026-12-01

### Other changes
- Ui: remove duplicate Glass category from Settings home ([`61b5dae`](https://github.com/maxcodl/PaperPlay/commit/61b5dae262ee38a39ba93f6cf9996b2623d6db75))

**Full changes:** [v1.25.0...v1.25.1](https://github.com/maxcodl/PaperPlay/compare/v1.25.0...v1.25.1)

## [1.25.0] - 2026-11-30

### Added
- Wire Smart Shuffle UI, queue dismiss/undo, settings, and USB backfill gate ([`4018530`](https://github.com/maxcodl/PaperPlay/commit/40185308e907332afc7c2dc67712fe0ec011246a))
- Integrate non-destructive Smart Shuffle queue overlay in PlaybackController ([`80a4bdc`](https://github.com/maxcodl/PaperPlay/commit/80a4bdcd50f04ec5f1ad6da71520af212bca9bd4))
- Add SmartShuffle engine and explicit Recommender cache invalidation ([`bd2f2a7`](https://github.com/maxcodl/PaperPlay/commit/bd2f2a7625214caed2b8a8810525705fa3238788))
- Add in-memory RecIndex, incremental Recommender, and eligibility filter ([`98097bc`](https://github.com/maxcodl/PaperPlay/commit/98097bcebb7363171f7aad13dba77059f6005d4b))

### Other changes
- Core: fix Smart Shuffle play/pause and Next queue desync ([`6e8987b`](https://github.com/maxcodl/PaperPlay/commit/6e8987b0df48775fca5407816f374ce85b218b5b))
- Player: add atomic playWhenReady and incremental upcoming queue ops ([`d43f030`](https://github.com/maxcodl/PaperPlay/commit/d43f030640a4795c3defab86a87dede5569ee7cb))
- Recs: polish mix naming to avoid repeats and short weekdays ([`688c4e4`](https://github.com/maxcodl/PaperPlay/commit/688c4e45511db3ea0d5cecd33c4ac9e95c261d9e))
- Ui: wire descriptive mix names, on repeat tile, and even grid ([`1f4af43`](https://github.com/maxcodl/PaperPlay/commit/1f4af43d84e442c569502712c6fa10af707b719c))
- Recs: add on repeat tile and even home pill grid ([`e73434b`](https://github.com/maxcodl/PaperPlay/commit/e73434ba4252f64ce5586dd46c286f1ab540d76b))
- Recs: add mood and daylist mix naming ([`7f4684b`](https://github.com/maxcodl/PaperPlay/commit/7f4684b557583fa3c53e49e90c232f2a1aab569b))
- Add read-only library.sqlite hold-out evaluator CLI and Gradle task ([`c97d95f`](https://github.com/maxcodl/PaperPlay/commit/c97d95f4146fab6daf1f3b0435c91a80fb2a89de))
- Add DailyMixConfig, per-k silhouette logging, and apples-to-apples 2-opt cost ([`dd2df83`](https://github.com/maxcodl/PaperPlay/commit/dd2df83d9bb11d426002540924ab3056c9df9f75))
- Ignore local library dumps and SQLite files ([`77f0d3e`](https://github.com/maxcodl/PaperPlay/commit/77f0d3e9eb778cb11d9f471bc5f1946ccc80926d))
- Document Daily Mixes overhaul and manual test plan in CHECKLIST ([`f9dcf66`](https://github.com/maxcodl/PaperPlay/commit/f9dcf66b7ed6eb37b56a18c122eda9eef3c2a670))
- Wire stable daily mixes, refresh actions, Not now vs Never in mixes, and Excluded page ([`7c7c525`](https://github.com/maxcodl/PaperPlay/commit/7c7c525e5a789b0027005f6f876fd4030b6bdc48))
- Rank Home genre and artist tiles by Recommender score ([`5771d68`](https://github.com/maxcodl/PaperPlay/commit/5771d68a455f63b47c3e09081f96c23b15c182a1))
- Upgrade Daily Mixes clustering, composition, 2-opt ordering, and quality metrics ([`bd27cbb`](https://github.com/maxcodl/PaperPlay/commit/bd27cbb39422d560db207bce0984e148a84f98cc))
- Mirror recs logs to Activity log and fix release measurement plan ([`bc955ba`](https://github.com/maxcodl/PaperPlay/commit/bc955baf813230f4efdb75d10df6a2f0dbb6c5ce))
- Make Smart Shuffle PlaybackController tests deterministic ([`b56db0c`](https://github.com/maxcodl/PaperPlay/commit/b56db0c25726c9c7a349cf6b590bacc2913b904d))
- Poll backfill gate mid-run and test pause and resume on JVM ([`f5e69b5`](https://github.com/maxcodl/PaperPlay/commit/f5e69b5f68c340862644e4e1ae2274fb8fb6ef55))
- Run Smart Shuffle off main thread, test eligibility, reframe replay check ([`9772c90`](https://github.com/maxcodl/PaperPlay/commit/9772c90bb38b6eb29ce4b153477d5a00fbf480ca))
- Use soft decaying dismiss and exact undo for Smart Shuffle ([`9b0a8cd`](https://github.com/maxcodl/PaperPlay/commit/9b0a8cd80c54b44f6d7362bab876663d66e24428))

### Maintenance
- Add Smart Shuffle playback stability checklist items ([`899ec27`](https://github.com/maxcodl/PaperPlay/commit/899ec27c65491a5b8ec13e190b3923b27e1d8b48))
- Add Home mix naming and On repeat checklist items ([`59f64e5`](https://github.com/maxcodl/PaperPlay/commit/59f64e53fbc1f3c0fa65b9083ccc8e1983a1effb))
- Remove unreleased changelog section ([`d4dcc1d`](https://github.com/maxcodl/PaperPlay/commit/d4dcc1d63ba73fc084f3a5a862dc4a57687e03a6))

**Full changes:** [v1.24.0...v1.25.0](https://github.com/maxcodl/PaperPlay/compare/v1.24.0...v1.25.0)

## [1.24.0] - 2026-11-30

### Added
- Search groups can be renamed, hidden and have songs taken out, and follow tag edits ([`181b401`](https://github.com/maxcodl/PaperPlay/commit/181b401727082513516e149e9fa98824fa55d5e2))

### Fixed
- Dolby Atmos songs can be seeked; format badge stays beside the artist ([`db87110`](https://github.com/maxcodl/PaperPlay/commit/db871109c8929e3ea6237a29151402d363a4984c))

**Full changes:** [v1.23.9...v1.24.0](https://github.com/maxcodl/PaperPlay/compare/v1.23.9...v1.24.0)

## [1.23.9] - 2026-11-30

### Other changes
- Checklist: no purple flash between songs ([`edeb88a`](https://github.com/maxcodl/PaperPlay/commit/edeb88a2387b9903ae78751c8689ed12870e7550))
- Player keeps the last cover's colours until the next cover's are ready ([`a62362c`](https://github.com/maxcodl/PaperPlay/commit/a62362cd4ba9af8d11c8708a587b36f860d58cba))

**Full changes:** [v1.23.8...v1.23.9](https://github.com/maxcodl/PaperPlay/compare/v1.23.8...v1.23.9)

## [1.23.8] - 2026-11-30

### Other changes
- Extra bot scans take over the posts that bot sent; Song info shows the owning bot ([`2196ff9`](https://github.com/maxcodl/PaperPlay/commit/2196ff9419a9c27e6f5c82009108b5d98b665a90))
- The bot that sent a song's post takes the song over ([`715ea62`](https://github.com/maxcodl/PaperPlay/commit/715ea62748f742fe12def0b211182348a2106dc6))
- Bots load the chat before reading a song post; debug log names the post's sender ([`c55ba8f`](https://github.com/maxcodl/PaperPlay/commit/c55ba8f314709c3049235e4c1c7d39f6966b96e9))
- A post the main bot gets 404 for goes to the other bots and the account, not its file id ([`a3cc131`](https://github.com/maxcodl/PaperPlay/commit/a3cc1313dbb0651a48bec3a8a76166cb151a6dfc))
- Songs the main bot cannot see play through their file id, other bots or the account ([`6cc0a95`](https://github.com/maxcodl/PaperPlay/commit/6cc0a95b54d17a4af245e85bb73656c328f811df))
- Full debug log switch, Activity log button and Song info saved data view ([`4445dc1`](https://github.com/maxcodl/PaperPlay/commit/4445dc170c179d449476e86fe33fc99ef0700b8f))

### Maintenance
- Songs another bot sent, owner in Song info, full debug log ([`2e938a0`](https://github.com/maxcodl/PaperPlay/commit/2e938a037e514d8370cb4d5784f792a0d4728d39))

**Full changes:** [v1.23.7...v1.23.8](https://github.com/maxcodl/PaperPlay/compare/v1.23.7...v1.23.8)

## [1.23.7] - 2026-11-29

### Other changes
- Player: Button colour setting (cover, wallpaper or plain), cover by default ([`1bebf6c`](https://github.com/maxcodl/PaperPlay/commit/1bebf6cd9805be050696124e61bb57cb00459fd8))
- Player buttons take the cover's colour; Glass button style removed ([`c027c0d`](https://github.com/maxcodl/PaperPlay/commit/c027c0d7bbf7a6f93d4fdfaecb2e3a6bd69d3d2a))
- Adding to a playlist imported from Spotify also adds the song on Spotify ([`eeb4b6a`](https://github.com/maxcodl/PaperPlay/commit/eeb4b6ab797e28a7152fdc6158abb808bf03d4dc))
- Spotify: ask for permission to change playlists; Add to playlist can add the song to your own Spotify playlists ([`4a2b7ec`](https://github.com/maxcodl/PaperPlay/commit/4a2b7ece07c6896cdf3c15b35846fc5e4020297f))
- Indexed chat songs: tags and cover from the file, kept a day, add to playlist copies first, plus button in the modern player ([`729015b`](https://github.com/maxcodl/PaperPlay/commit/729015b3518c64be902ecc734a4bd3b6ea225512))
- Next songs download only after the playing one is on the device ([`d0b30d6`](https://github.com/maxcodl/PaperPlay/commit/d0b30d6ce21930f51e36e89461ff93fb999033b4))
- Aurora music waves use the soft white ribbon colours ([`7d0aff4`](https://github.com/maxcodl/PaperPlay/commit/7d0aff412668dbfcb05975eb915407b998d82699))
- Standby particles: bass, vocal and bright parts side by side, twice the sparks ([`5ccdc05`](https://github.com/maxcodl/PaperPlay/commit/5ccdc0551575ebf3de34b7d02d369181475e9c59))
- Standby: only status bar alerts, particles back to the beat and up to the widgets when upright ([`5b42ea7`](https://github.com/maxcodl/PaperPlay/commit/5b42ea765c740ffa25893c0071df10d001bb3fbe))
- Standby particles: steady sparks at any level, beat bursts, climb with the bass to the top ([`b628dda`](https://github.com/maxcodl/PaperPlay/commit/b628dda0f5829f7dd236b43f9b0bb247b4751d3c))
- Standby: Intensity slider for every animation, more sparks for Particles ([`d8a9bf6`](https://github.com/maxcodl/PaperPlay/commit/d8a9bf6847226cb7dbd09dc6e0cb7018aa99ba0d))
- Song info: YouTube channel names, artist in the title, unmixed album version and one-letter tags match ([`982eda2`](https://github.com/maxcodl/PaperPlay/commit/982eda2acaf3a5e3dff880cb10b45e2cdb7ccb42))

### Maintenance
- README, checklist and agent rules for song info, standby, indexed chat songs, Spotify adding and player buttons ([`c4e203a`](https://github.com/maxcodl/PaperPlay/commit/c4e203a9e2c41ab0759227bab1c42f01b946dfbd))

**Full changes:** [v1.23.6...v1.23.7](https://github.com/maxcodl/PaperPlay/compare/v1.23.6...v1.23.7)

## [1.23.6] - 2026-11-29

### Other changes
- Song info: match titles without track numbers, mix and video tags, cut titles, and a leading The ([`19ea042`](https://github.com/maxcodl/PaperPlay/commit/19ea04216b9bb6074c898e96bd701025d7c2186f))
- Song info left page in section cards ([`4c1864b`](https://github.com/maxcodl/PaperPlay/commit/4c1864bc77986cb337ffbcc2bdd499eb94afd1b6))
- Popups, toasts and menus are solid when Dialogs is Material; log Spotify's rejected answers ([`35e5746`](https://github.com/maxcodl/PaperPlay/commit/35e574653c79f1ed11c0f589a5c2df630ba8bd8e))
- Song info: a sure Spotify match skips the slow sources; genre from iTunes ([`3ccc1a6`](https://github.com/maxcodl/PaperPlay/commit/3ccc1a63da3a23e160999c5cdcc2e1bf9b9b696c))
- Mini player has its own Glass or Material choice ([`6e9d037`](https://github.com/maxcodl/PaperPlay/commit/6e9d0378222fc0adb50a3b8cb1caa70a9a1b1c19))
- Bar and mini player: Material is solid, Glass uses the Glass page blur ([`5ef5030`](https://github.com/maxcodl/PaperPlay/commit/5ef503039b5f1140390e9378549dfec8386f7b1d))
- Song info: retry busy MusicBrainz, skip region-closed Deezer search, add Spotify, match songs with no artist ([`b3a8ad6`](https://github.com/maxcodl/PaperPlay/commit/b3a8ad67495335eaa80179e04654982337f7ba1c))
- Drop a leftover comment ([`9882125`](https://github.com/maxcodl/PaperPlay/commit/9882125afd89b6cfe9a334e9b9871088ad6530b9))
- Fetching from chats reuses the main chat's song list instead of rebuilding it per track ([`3c81747`](https://github.com/maxcodl/PaperPlay/commit/3c81747be730cb97c05ee77aac5a4e090654b0f8))
- Tabs stay built once opened, so switching does not rebuild them ([`cf09b44`](https://github.com/maxcodl/PaperPlay/commit/cf09b44ad858dee91e6b983249d441f8e353ab95))
- Player background is blurred from the first frame ([`cf4a925`](https://github.com/maxcodl/PaperPlay/commit/cf4a925d17632876068e1764d85ecf491d397be7))
- Player background blurred like the app background, with its own Dim; Tasks list scrolls under the bars ([`a2db580`](https://github.com/maxcodl/PaperPlay/commit/a2db58013171ac3118b787f647963c67d2169b58))
- Glass bar follows the tint setting; no outline around covers ([`bdacbd3`](https://github.com/maxcodl/PaperPlay/commit/bdacbd3c2f0724c03ab5f708b1b553ff82f71f33))
- Spotify: refresh all imported playlists, imported ones listed first ([`358cfaf`](https://github.com/maxcodl/PaperPlay/commit/358cfafdec00d8473b1eee2b06215c0fb95dac30))
- Section cards on account, bots, tasks, scan, uploads and chat pages ([`bcff779`](https://github.com/maxcodl/PaperPlay/commit/bcff779ca7976dc941062ff9d60af1414c4edb26))
- Glass bar and mini player blur the page behind them; every card has the same corners ([`c2910e4`](https://github.com/maxcodl/PaperPlay/commit/c2910e4dcda1cc513c3dc8ad1f982b5de9e4e411))
- Smoother scrolling: plain rounded corners, background painted once, no hidden window background ([`c02ff6a`](https://github.com/maxcodl/PaperPlay/commit/c02ff6acf79f1e4bdc4f1137b0b78b2c24d7be67))
- Text-only page headers; song lists hide their top while scrolling ([`a89de78`](https://github.com/maxcodl/PaperPlay/commit/a89de783414304d70ca1ae83b56599e63b6914a9))
- Settings pages in section cards; Connection folds its setup parts; fewer redraws while scrolling ([`56998a0`](https://github.com/maxcodl/PaperPlay/commit/56998a0305a6e930db0c9dae3b60c6fc9613524a))
- Scan page bar shows overall progress ([`0981d35`](https://github.com/maxcodl/PaperPlay/commit/0981d3522dcde859211e2d6825746849cc615e8c))
- At most 5 bots; scan page shows each bot's progress and keeps every line ([`effcc3f`](https://github.com/maxcodl/PaperPlay/commit/effcc3fe4dd547fa78128b6a6c430333f7ab895d))
- Scan library: bots read each chat at the same time, each at its own pace ([`ba0d87b`](https://github.com/maxcodl/PaperPlay/commit/ba0d87b1de3e7ad3d68e82aba2e7bb7e3502a841))
- Scan card text fits one line ([`1688be7`](https://github.com/maxcodl/PaperPlay/commit/1688be71c4fbef831af186adab3f4f51d210db95))
- Clearer upkeep button names, pages scroll clear of the scan card ([`20423d1`](https://github.com/maxcodl/PaperPlay/commit/20423d1ae9508a657c7e7876be9de70ea511268e))
- Delete: load posts before deleting so Telegram is told ([`29c5862`](https://github.com/maxcodl/PaperPlay/commit/29c5862dd102354769f87da0331214a795fe3fd7))

**Full changes:** [v1.23.5...v1.23.6](https://github.com/maxcodl/PaperPlay/compare/v1.23.5...v1.23.6)

## [1.23.5] - 2026-11-29

### Other changes
- Checklist: pushed ([`e3f363b`](https://github.com/maxcodl/PaperPlay/commit/e3f363b6d2d84068a6bb41bec527ae6b94943c2d))
- AGENTS: restart on song place change, genre groups, status placement ([`32a46c8`](https://github.com/maxcodl/PaperPlay/commit/32a46c820cdb4cc4cf358acf3af045a815ec762c))
- README: SD card, Dolby, Search sections, Appearance pages, device names ([`a1d6ca0`](https://github.com/maxcodl/PaperPlay/commit/a1d6ca077075a99442532660423df0d9ece6bd6a))
- Status message as wide as the toasts, whatever its text ([`88f8fe9`](https://github.com/maxcodl/PaperPlay/commit/88f8fe99e58c54a3b9f6bbeb2b0c8ac4c86671b9))
- Scan status fits one line: chat, percent and new songs only ([`88a8e41`](https://github.com/maxcodl/PaperPlay/commit/88a8e4140704584884fd948999e689b2187b7877))
- Checklist: new things to check ([`ef66d24`](https://github.com/maxcodl/PaperPlay/commit/ef66d24b5942eb71835c25217c5dd69f75472f73))
- Checklist: partly done items finished ([`50319da`](https://github.com/maxcodl/PaperPlay/commit/50319dab29ad70a02d919483492d72e8d74931e6))
- Search: hits of the decades from Deezer; status shown like the toasts above the mini player; linked devices go by their own names ([`64076c3`](https://github.com/maxcodl/PaperPlay/commit/64076c3035226a14af12477d6616720d18347bbe))
- Edit tags: one-tap Move to genre ([`872b16b`](https://github.com/maxcodl/PaperPlay/commit/872b16b2b7aa3c182dbe1106576b8acca8572bc7))
- Status message as a slim pill above the mini player instead of over the page title ([`7c1d77f`](https://github.com/maxcodl/PaperPlay/commit/7c1d77fe5e70d6cc0bb543e0735a17575ca9b063))
- Checklist: work list after 29 Nov ([`f86bcfd`](https://github.com/maxcodl/PaperPlay/commit/f86bcfda5d367876d10b4221c55a2cdfef09275e))
- Search: decades, languages and genres sections, instrumental songs, cached previews; real cover sizes; account database stats; wallpaper icon colour; restart after a restore ([`2981c27`](https://github.com/maxcodl/PaperPlay/commit/2981c2769fb5b04fa1745ecbf13376aa4571549d))
- Checklist: what to check and what is left after 29 Nov ([`d312516`](https://github.com/maxcodl/PaperPlay/commit/d312516c65ec0d8da03a0b1079d3fc8420c1275e))
- Phonk, Funk, EDM, Instrumental and Karaoke genres; hide a playlist from Home with a long press; song info lookups in the Activity log ([`c1993d1`](https://github.com/maxcodl/PaperPlay/commit/c1993d1b739c61f9fb587d604820604291143743))
- Genres: one Devotional group again; songs with only a store label (Christian, Worldwide) re-filed by Deezer's album style ([`8aad1c8`](https://github.com/maxcodl/PaperPlay/commit/8aad1c89a0144a634e6d42f67271f636fbb5c629))
- Genres: fill missing ones (artist's other songs, then iTunes), No genre yet tile, mixes and shelves use the groups, religious music split by tradition ([`c1bca97`](https://github.com/maxcodl/PaperPlay/commit/c1bca975ae119b7f1ec7b31de5e1518719b0e7f5))
- Genres grouped by kind of music: spellings, other languages and junk names merged ([`0dd316e`](https://github.com/maxcodl/PaperPlay/commit/0dd316e3273afe8ff158712e3217a641c7ac468d))
- Search: genre tiles made of their own covers, in the style of the Home mix cards ([`8cd07c0`](https://github.com/maxcodl/PaperPlay/commit/8cd07c08b8ca2926edbfaba119e8232af93973e8))
- Tabs glide sideways in the order of the bar instead of fading out and in ([`7910702`](https://github.com/maxcodl/PaperPlay/commit/79107020b99ae0e9911d1d40fd4339f10a2551b7))
- Cover background: blur follows the slider smoothly, Dim works in the Modern style ([`a485c13`](https://github.com/maxcodl/PaperPlay/commit/a485c13a4aaf7defb9ed3c07d8e5ffd7cb71e69a))
- One Cover background with picture, blur and dim; Appearance menu as cards; True black cards follow the colour source ([`251f251`](https://github.com/maxcodl/PaperPlay/commit/251f251d946d7812235bcb8185a953ac3f0f79ef))
- Settings: Appearance as a short menu of pages, glass choices on the Glass page, one Colours from choice that also sets the bars ([`ec390cf`](https://github.com/maxcodl/PaperPlay/commit/ec390cff8571f24a0c2ff71d7d601fc818a79ff3))

**Full changes:** [v1.23.4...v1.23.5](https://github.com/maxcodl/PaperPlay/compare/v1.23.4...v1.23.5)

## [1.23.4] - 2026-11-28

### Other changes
- Bottom bars: own corner size, and a switch to keep them neutral instead of tinted by the cover ([`03ced4e`](https://github.com/maxcodl/PaperPlay/commit/03ced4e01c51c54f1930c8fdadc2a65586ff806d))
- Modern player: no cover edge line, own button corner slider, icon colour (cover colour or gradient) ([`8ec1f7e`](https://github.com/maxcodl/PaperPlay/commit/8ec1f7eef900ff19feb3e618748a315a6df19cfa))
- Fix the build: set the deleting list directly ([`23deb3a`](https://github.com/maxcodl/PaperPlay/commit/23deb3a6c5083f9c4872a8c586163ecb5d0efd43))
- Deleting songs: says so at once and hides them right away; playlist Spotify refresh survives leaving the page; waves stay up on return ([`00fc5c0`](https://github.com/maxcodl/PaperPlay/commit/00fc5c047e4d613e94c8972ed495f67d40981a75))
- Music waves rise with the loudness of the song ([`051d840`](https://github.com/maxcodl/PaperPlay/commit/051d8402a789866b465a2d8ce40dba782d95b3da))
- Seek bar never steps back on a late position update; music waves smooth again (three soft crests per part) ([`c1e0b1a`](https://github.com/maxcodl/PaperPlay/commit/c1e0b1a3812a7adfb08c07f1e119b0b6d8f78ffc))
- Modern player: sharp backdrop at zero blur; own background, button style, shape, coloured play button and which buttons show ([`7990c06`](https://github.com/maxcodl/PaperPlay/commit/7990c060803fb238c9c354b49786a6b20f4ba2a9))
- Aurora with the music: three waves for bass, voices and the rest, drawn from the live bands and tighter timing ([`8ee904b`](https://github.com/maxcodl/PaperPlay/commit/8ee904b3e3a047bbba52e50536777c152930af20))
- Format chips say Dolby or Dolby Atmos; the exact codec stays in Output info ([`71cbd3c`](https://github.com/maxcodl/PaperPlay/commit/71cbd3cadcd0d23a61835948159c6f5de6a3a294))
- Android: FFmpeg audio decoder for formats the phone cannot decode (Dolby Digital Plus) ([`b4c0555`](https://github.com/maxcodl/PaperPlay/commit/b4c055525714aaf61cce617ee9bea33ec3e43d25))
- Skip a song whose sound the phone cannot decode (Dolby Digital Plus) instead of playing silence; player title centred ([`ba7796a`](https://github.com/maxcodl/PaperPlay/commit/ba7796a1948da2da8353ca79a6aab2efa961e994))
- Song length from the player when the file had none; Hi-Res chip without the format ([`cc0de82`](https://github.com/maxcodl/PaperPlay/commit/cc0de82bff7371b8cc94dd48dc6a7be42da27bce))
- Song menu: nearly solid with matching corners, album name without the bracket, player menu drops what the player already has ([`dd2475c`](https://github.com/maxcodl/PaperPlay/commit/dd2475cc07d7856cd62597691655eca7dea1943a))
- Aurora Wave: option to move with the music (bass, low, mid and high lift the ribbons) ([`a3cfd5b`](https://github.com/maxcodl/PaperPlay/commit/a3cfd5ba1b454676a7a6aff57c6d59827cbcc1b2))
- Seek bars glide at about 30 steps a second (player, Standby, PC); one Hi-Res chip with the format, badge row wraps ([`7c54969`](https://github.com/maxcodl/PaperPlay/commit/7c54969b0aa069a8df19f686c6b78466e04b6676))
- Song place switch: restart the app on Android, delete old song stores at the next start ([`61a7d63`](https://github.com/maxcodl/PaperPlay/commit/61a7d638d5632a8917c1fc0a5a7a54ce7deb5ad2))
- Storage: keep songs on the phone or the SD card (PC: any folder), free space per place, remove all kept songs ([`810f8c5`](https://github.com/maxcodl/PaperPlay/commit/810f8c5b1f04b641609d7afc1d0106986dd793b6))

**Full changes:** [v1.23.3...v1.23.4](https://github.com/maxcodl/PaperPlay/compare/v1.23.3...v1.23.4)

## [1.23.3] - 2026-11-27

### Other changes
- PC: draw with Direct3D and a 128M graphics cache; frame probe for the real app ([`e8fa4c2`](https://github.com/maxcodl/PaperPlay/commit/e8fa4c2c5ee2b7b90552c3358fc27aeb5d33d925))
- Delete button on album and artist pages, for that exact album or artist only ([`49ab8e0`](https://github.com/maxcodl/PaperPlay/commit/49ab8e0ead5ac357f4cfc3359ded382d5e92bbf3))
- Albums and Artists: cleaned names, merged editions, separate artists, search, sort, filters and A-Z ([`8a9d410`](https://github.com/maxcodl/PaperPlay/commit/8a9d41078ee4abec854f4e300243eafe97932950))
- Sound output picker in the PC player bar ([`02a62d2`](https://github.com/maxcodl/PaperPlay/commit/02a62d27701ab421716cedcf446a382805aa3b6d))
- Glass preview matches real glass parts and stays pinned; pinned list bar uses the card's glass ([`1df2e1a`](https://github.com/maxcodl/PaperPlay/commit/1df2e1aa5c0b126b3dae5a52ff6ae4b12df6514c))
- AutoEQ entry can be turned off from the list ([`0685af0`](https://github.com/maxcodl/PaperPlay/commit/0685af00535edda58c1cb900a17aa6bf41bbc2df))
- Slide-up panels open fully on the PC, so the mouse wheel scrolls them ([`3867f42`](https://github.com/maxcodl/PaperPlay/commit/3867f422a05b1ee0385cb2277724be322e80b6ad))
- No scroll bars on the PC ([`ec54c0e`](https://github.com/maxcodl/PaperPlay/commit/ec54c0e033e4f7afda111c84b87eceab38e97d46))
- More room between Recently played and the tiles, and under the search bar ([`378d078`](https://github.com/maxcodl/PaperPlay/commit/378d078cd10238c6d0214110617096f3650a2ff1))
- PC joins the Windows media controls, so media keys go to the last app used ([`3b9222e`](https://github.com/maxcodl/PaperPlay/commit/3b9222e146bee2961884894f3d5e6e7337c77151))
- PC keeps sound settings per output and turns bit-perfect off on Bluetooth ([`517081d`](https://github.com/maxcodl/PaperPlay/commit/517081db9c4b45a0416ac133a923ebdb439305ee))

**Full changes:** [v1.23.2...v1.23.3](https://github.com/maxcodl/PaperPlay/compare/v1.23.2...v1.23.3)

## [1.23.2] - 2026-11-26

### Other changes
- Continuous corners like iOS for every part that follows the corner settings ([`9b95b5a`](https://github.com/maxcodl/PaperPlay/commit/9b95b5a31732fc5094daa0f228f9a7ce682ee1f2))
- Tray menu ends above the clicked icon, also with a taskbar that hides itself ([`c756707`](https://github.com/maxcodl/PaperPlay/commit/c756707069bbd5bdbd001fe35d3d39bf8a4a0ca8))
- Tray menu opens above the taskbar ([`30c2cba`](https://github.com/maxcodl/PaperPlay/commit/30c2cbaf874d8818d67d06c981a57b5ea2f397b1))
- Tray menu: no empty space below Quit ([`8d6e99a`](https://github.com/maxcodl/PaperPlay/commit/8d6e99a43f684cae5847b5e896c162be0881cb08))
- PC profile uses the new profile page, in two columns on a wide window ([`273f6c4`](https://github.com/maxcodl/PaperPlay/commit/273f6c4361f2e8768f17db79d66c3cc693436129))
- PC sidebar: no scrollbar over the icons ([`6375b7d`](https://github.com/maxcodl/PaperPlay/commit/6375b7d8c942afcfb64acf2823840b9b2bdb962e))

### Maintenance
- 26 Nov work, and songs are never removed for another device's gone list ([`ea436e3`](https://github.com/maxcodl/PaperPlay/commit/ea436e37e71459fe455c0470183542e1e014f000))

**Full changes:** [v1.23.1...v1.23.2](https://github.com/maxcodl/PaperPlay/compare/v1.23.1...v1.23.2)

## [1.23.1] - 2026-11-26

### Other changes
- Revert "A post another device found gone from Telegram leaves this library too" ([`5e98111`](https://github.com/maxcodl/PaperPlay/commit/5e9811161bd5f971c76f72ec4fe1486960cdfe10))

**Full changes:** [v1.23.0...v1.23.1](https://github.com/maxcodl/PaperPlay/compare/v1.23.0...v1.23.1)

## [1.23.0] - 2026-11-26

### Added
- Rewrite Android Profile page for Default and Modern styles ([`d98120f`](https://github.com/maxcodl/PaperPlay/commit/d98120fd5b2a8093e6841c449ddefb23478b4835))
- Modern Android UI foundation, tokens, backdrop host, and prefs ([`6f1719e`](https://github.com/maxcodl/PaperPlay/commit/6f1719e1e7bb9403a34a87e134a6782baaddb8e5))

### Other changes
- Simplify Settings Appearance App style selector ([`267e1e1`](https://github.com/maxcodl/PaperPlay/commit/267e1e15066da242cad55d346d936c2f83d65017))
- Unify mini-player hide and add Modern swipe-down hide and expand gestures ([`7a389e7`](https://github.com/maxcodl/PaperPlay/commit/7a389e77487d2e6c05e0df3765ca7062d2174ab8))

**Full changes:** [v1.22.0...v1.23.0](https://github.com/maxcodl/PaperPlay/compare/v1.22.0...v1.23.0)

## [1.22.0] - 2026-11-26

### Improved
- Unify ambient and background animations on shared visibility-gated clock ([`7ca63ef`](https://github.com/maxcodl/PaperPlay/commit/7ca63ef59b21d29b1b579fad548d635ece510610))
- Share skeleton shimmer clock and unify list and Home animations ([`eda2f41`](https://github.com/maxcodl/PaperPlay/commit/eda2f417dcecad92dc6d60e54c36bb51c49b4cc7))
- Stage FullPlayer content and defer wave/glass effects until settled ([`17adb8f`](https://github.com/maxcodl/PaperPlay/commit/17adb8fc82729e41423ecc2b8f675b218fa69e84))
- Defer Modern glass blur during sheet slide and prewarm cover/output ([`4f41447`](https://github.com/maxcodl/PaperPlay/commit/4f4144703bc23dcc188073f45719ac84289f5e5c))
- Remove SongRow BoxWithConstraints, hoist regex, and optimize CoverImage/skeleton ([`de71dbc`](https://github.com/maxcodl/PaperPlay/commit/de71dbc5c2a9d88da9909b504b6b7d57e254411e))
- Stabilize LocalPageTop state and defer g0 reads out of MainShell ([`b0fe07d`](https://github.com/maxcodl/PaperPlay/commit/b0fe07ddd447d8ebaa670fb9f4a0beaf207a8ea1))
- Compute CoverSeeds off main thread with per-URI Compose state ([`24a5e2c`](https://github.com/maxcodl/PaperPlay/commit/24a5e2c8d21f3f38c4208b7b15385b89484ebbcb))
- Eliminate per-buffer PEQ re-upload and allocations on audio path ([`8d19b62`](https://github.com/maxcodl/PaperPlay/commit/8d19b62814fb25642990105e7f78f187cbab41a7))

### Added
- Add unified Motion tokens, shared AmbientClock, system reduce-motion, and Motion Lab ([`a4bfd22`](https://github.com/maxcodl/PaperPlay/commit/a4bfd22821778f41fb398dc19256a8ec012678bb))
- Add layer-based shared cover transition synced to sheet progress ([`d0c7669`](https://github.com/maxcodl/PaperPlay/commit/d0c7669eff89db99581e13e1e5ae7a385205b908))
- Add PlayerSheetHost, unified drag gesture, back cancel, and system bar tint ([`b843b5e`](https://github.com/maxcodl/PaperPlay/commit/b843b5e2af08133f2ca461b2c3443783e8658898))
- Add PlayerTransitionController state machine and motion tokens ([`9e1de46`](https://github.com/maxcodl/PaperPlay/commit/9e1de467be067035cf216c2ccf2cf14524a51462))

### Fixed
- Order drawWithContent before layerBackdrop and decouple Modern glass settle ([`3e33571`](https://github.com/maxcodl/PaperPlay/commit/3e335715ea61329845372b6d2a893f474bc2d190))
- Add covered hysteresis and keep underlying page mounted ([`76de5f6`](https://github.com/maxcodl/PaperPlay/commit/76de5f676a808efa15d7ed43d2b9bfe5fe01c584))
- Use critically damped sheet spring and clamp translation ([`c7560d1`](https://github.com/maxcodl/PaperPlay/commit/c7560d1f550e24df78104be34ce61405ae4a0695))
- Raise AppEvents cover-cache clear threshold to TRIM_MEMORY_BACKGROUND ([`18e795e`](https://github.com/maxcodl/PaperPlay/commit/18e795ebc1012c5256d1f399b7bb9da7e018e15a))
- Publish CoverSeeds in mutable snapshot and unblock FileCoverLoader ([`0e505b9`](https://github.com/maxcodl/PaperPlay/commit/0e505b985a73850e7c908b082ca2a0c54ac5804b))
- Restore full-bounds diagonal shimmer draw in HomeSkeleton ([`0cfe278`](https://github.com/maxcodl/PaperPlay/commit/0cfe27885dd8a509764825d8fc5ff5bd300dc83b))
- Harden Rust EQ reconfigure/NaN/zero-alloc JNI and UAC1 probe volume fallback ([`98fa7c2`](https://github.com/maxcodl/PaperPlay/commit/98fa7c2eecb7718ce7c3c47a5b74811de4a98af2))
- Dispatch JvmPlayerEngine playing work to vlc-cmd and guard post-release cmds ([`0707be3`](https://github.com/maxcodl/PaperPlay/commit/0707be391a2c7a986b47a39b78e48805fabc6383))
- Clear mpv filters in exclusive mode, free ctx on init failure, and stop 4Hz idle poll ([`d99aaf8`](https://github.com/maxcodl/PaperPlay/commit/d99aaf83eb96eb6d73a4195a832f7f504a89b015))
- Remember desktop AppEnv, scope mini window state, and remove taskbar poll loop ([`8f0760d`](https://github.com/maxcodl/PaperPlay/commit/8f0760de331d07637413216707e57e0aa4cae30a))
- Close Skia image handles on desktop, trim cover cache, and stop truncating logcat ([`1321366`](https://github.com/maxcodl/PaperPlay/commit/13213664cc747c3511b7f721095ffccdd8903ef8))
- Pause idle BitPerfect/Standby animations and block touches behind Onboarding ([`b45889e`](https://github.com/maxcodl/PaperPlay/commit/b45889ef188c583b4c1f94087dfeb58b023884dd))
- Throttle AddressBook.learn writes and clear Netplay external sources on leave ([`669d8d7`](https://github.com/maxcodl/PaperPlay/commit/669d8d720270f7b795010a522f4040cc40f7b417))
- Guarantee AppServices runtime teardown, lazy close, and flushCache draining ([`7512417`](https://github.com/maxcodl/PaperPlay/commit/75124174959f1f2447ccacc606f92e5913ade94b))
- Synchronize Uploader sent map and remove O(N^2) enqueue scan ([`c68becf`](https://github.com/maxcodl/PaperPlay/commit/c68becf8cf17936befdf3388e4f266de86174c05))
- Synchronize BotPool clients map and shut down failed extra-bot sessions ([`194402c`](https://github.com/maxcodl/PaperPlay/commit/194402c726466b9028a611b1f40a573e348f93d4))
- Synchronize CoverService giveUps, fix upgrade queueing, and reuse album covers ([`89bb107`](https://github.com/maxcodl/PaperPlay/commit/89bb107a6a7ab2784466a2cedebf719e243420c4))
- Stop UsbAudioManager volume poll spam, ContentObserver leak, and duplicate receiver ([`573d659`](https://github.com/maxcodl/PaperPlay/commit/573d65990867840d0a98602907af771d123ecb90))
- Prevent handle double-free and wake lock leak in legacy UsbAudioStreamer ([`a983cfe`](https://github.com/maxcodl/PaperPlay/commit/a983cfeebe1f7fdd19af78170003a04d4b4d7546))
- Avoid MainActivity leak in watchActivity and guard UpdateInstallReceiver on API < 33 ([`8073aa4`](https://github.com/maxcodl/PaperPlay/commit/8073aa43e6b0d291105992fe3102911f13671987))
- Clear activePlayer on destroy and detach old loggingListener on rebuild ([`16ce9d2`](https://github.com/maxcodl/PaperPlay/commit/16ce9d2be70862ab6f7528cf50ebc68e9c102f95))
- Preserve queue items across bit-perfect rebuild on STATE_ENDED ([`35cc3f9`](https://github.com/maxcodl/PaperPlay/commit/35cc3f994ebfe75272b0ae67a9477b5deba2f8c1))
- Keep UsbThreadHelper in ProGuard and clear JNI_OnLoad exceptions ([`ef5c611`](https://github.com/maxcodl/PaperPlay/commit/ef5c61178e9ef3c3ebf78ded972be0c5d28089fa))

### Other changes
- Log: what downloaded each minute and why, and where the song storage is ([`f022542`](https://github.com/maxcodl/PaperPlay/commit/f02254208cc957738ba9ead4786bf8c6f02c7480))
- Duplicates: copies whose length was never read are found by their file size ([`8c8fb8e`](https://github.com/maxcodl/PaperPlay/commit/8c8fb8e8e0fbfd3746ea674009e944803a79e55e))
- A post another device found gone from Telegram leaves this library too ([`9dd25eb`](https://github.com/maxcodl/PaperPlay/commit/9dd25eb7afd502fdf0c451e3740f0b2978d8bee8))
- A device that another one drives stops controlling that one, so neither shows the other as playing ([`d068241`](https://github.com/maxcodl/PaperPlay/commit/d068241695b7a56b61d1438506c64374790cea3f))
- Standby turns within half a second: the raw motion sensor instead of the slow gravity sensor ([`b523a5f`](https://github.com/maxcodl/PaperPlay/commit/b523a5fba0835c6d73b126fd746c046fdc87f772))
- Standby: the rotation button shows whether it is on, and says so when tapped ([`ca44eb3`](https://github.com/maxcodl/PaperPlay/commit/ca44eb38527a1c8cea6c72586567cdf5378d2129))
- Standby: the rotation button fades out like the settings button ([`da068eb`](https://github.com/maxcodl/PaperPlay/commit/da068ebf7ecc598a248aa0ff87e4237d278f2c0f))
- Standby turns the right way, also when the phone leans back, and no longer flips near 45 degrees ([`db99928`](https://github.com/maxcodl/PaperPlay/commit/db999286904fb60b7bdb464b7b1154fd08391446))
- Add deep-buffer, PLL, 144Hz, and 64-band Standby visualizer tests ([`678ac38`](https://github.com/maxcodl/PaperPlay/commit/678ac38b74e445bd56136087deb1926e660a25cd))
- Upgrade Standby refresh rate lock and 64-band Bezier/capsule visuals ([`815bdde`](https://github.com/maxcodl/PaperPlay/commit/815bdde30b0c62e64dddf24e94fe9e28cab71403))
- Fix AudioTap deep-buffer history, PLL clock, and display latency sync ([`a12b8be`](https://github.com/maxcodl/PaperPlay/commit/a12b8becaf09c863df94b1ff3601d7f5011fd50a))
- Finalize AudioTap tests and update checklist for Standby visualizer ([`514e6e3`](https://github.com/maxcodl/PaperPlay/commit/514e6e36bd9c78ac3c8d9646a0b677ae79edc1a8))
- Add offline reference analyzer and objective AudioTap/Standby tests ([`c57f80d`](https://github.com/maxcodl/PaperPlay/commit/c57f80d9305b728c8e46888566adda93d63ff04f))
- Retune StandbyVisual smoother, add sync offset slider and diagnostics HUD ([`bd6261a`](https://github.com/maxcodl/PaperPlay/commit/bd6261a1cf4315c71939c95f1fac29a7c6659da5))
- Redesign AudioTap with multi-res FFT, time-domain bass, and region AGC ([`1738f31`](https://github.com/maxcodl/PaperPlay/commit/1738f31338d5a42c925db546ff22a9e86f14a9f8))
- Update checklist for desktop motion rewrite ([`5e71e2e`](https://github.com/maxcodl/PaperPlay/commit/5e71e2e9d40cea29609f31e62f8a0e0ca16206b6))
- Pass motion bench args through Gradle desktopApp run ([`e21a192`](https://github.com/maxcodl/PaperPlay/commit/e21a19200d8723b95e4884c99fddfe8f168ea534))
- Add desktop frame metrics, Motion Lab desktop suite, and scripted benchmark ([`3872a05`](https://github.com/maxcodl/PaperPlay/commit/3872a05a3d7c6702cd4eea762832d1f38117b868))
- Eliminate desktop first-frame flash, wire file drop drag state, and gate idle loop ([`910a89b`](https://github.com/maxcodl/PaperPlay/commit/910a89b40b4deacfa1dbe9f516255350ebddb555))
- Wire desktop shell, now playing, mini window, and lists to motion system ([`fa41875`](https://github.com/maxcodl/PaperPlay/commit/fa418758b5444b3d202a4338a4b232440158946b))
- Add desktop input, tooltip, smooth wheel scroll, scrollbar, and drop overlay ([`df3cf78`](https://github.com/maxcodl/PaperPlay/commit/df3cf78212f6a88dc43398d7494a12af9475f786))
- Add desktop motion tokens and resize-resilient transitions ([`a245f4f`](https://github.com/maxcodl/PaperPlay/commit/a245f4fef78d1d599796cfb21521c9d60d103210))
- Ui: remove Standby Rhythm fallback and timer pulses, wire onset detector ([`6d94582`](https://github.com/maxcodl/PaperPlay/commit/6d9458225af4379538cf02b8abc0d05fcb03a18d))
- Audio: feed AudioTap on desktop mpv and vlcj via synced silent shadow decoder ([`f033d57`](https://github.com/maxcodl/PaperPlay/commit/f033d579315ef4c4dbb4d9e69148ae01f98f3fd8))
- Audio: feed AudioTap from all Android normal, engine, API34, and USB paths ([`2500773`](https://github.com/maxcodl/PaperPlay/commit/2500773dfafb2997d97a15c96adc35f16c809dc2))
- Audio: schedule AudioTap by playout clock, decimate high rates, add onset detector ([`6ead557`](https://github.com/maxcodl/PaperPlay/commit/6ead5577cb90b9053714f9ef11a7711e8ec6fda6))

**Full changes:** [v1.21.6...v1.22.0](https://github.com/maxcodl/PaperPlay/compare/v1.21.6...v1.22.0)

## [1.21.6] - 2026-11-25

### Other changes
- Opening a Spotify playlist no longer waits for the matching, which is also about six times faster ([`1597fe9`](https://github.com/maxcodl/PaperPlay/commit/1597fe946c447ecb1bf2e5bead1fb1966ebb7404))
- Index keys are worked out before the write, in smaller steps ([`792952b`](https://github.com/maxcodl/PaperPlay/commit/792952b6b006f2a860c1dc7d5c257bb7919f46e4))

**Full changes:** [v1.21.5...v1.21.6](https://github.com/maxcodl/PaperPlay/compare/v1.21.5...v1.21.6)

## [1.21.5] - 2026-11-25

### Other changes
- Online build names the tests that failed ([`df01374`](https://github.com/maxcodl/PaperPlay/commit/df01374f7ea2213b42ca2c94e9d1c45d3a2dc417))
- USB ring buffer: never reports more bytes than it holds while it is cleared ([`b8f6dee`](https://github.com/maxcodl/PaperPlay/commit/b8f6deeb53a5983c6a4b8b5518ca024a85fa4fa8))
- Missing list: one line and one button per song, possible matches first ([`81f55a7`](https://github.com/maxcodl/PaperPlay/commit/81f55a7fe2f178fae86a4321dc69870f401ea8e4))
- Spotify matching: a title that was cut off matches by its start, artist and length; no second copy is fetched of a song that is here ([`c15b8e0`](https://github.com/maxcodl/PaperPlay/commit/c15b8e0bd04c351d38b3f2d3706fa37addc0aacb))
- Music folders: folder picker on the phone, the path box is second choice, whole drives work ([`acf362e`](https://github.com/maxcodl/PaperPlay/commit/acf362eade2eae1cc4c9a8f91f95c3b64379da7a))
- PC folder window opens in front, and cancelling it opens no second one ([`6f0effb`](https://github.com/maxcodl/PaperPlay/commit/6f0effb73d268c88f85b47c880ed540b1f8e64ba))
- New songs join their Spotify playlists at once; the missing list offers songs of the library ([`989108a`](https://github.com/maxcodl/PaperPlay/commit/989108a91519ec0030d4e2ceef0af4f1cbbb890c))
- Spotify matching: artist lists, film credits, version words and accents in a title no longer hide a song ([`18f4093`](https://github.com/maxcodl/PaperPlay/commit/18f409378a7a5ef9be43ffddd7b1b7dd69b22e24))

### Maintenance
- Spotify matching and folder picker ([`7cd46ca`](https://github.com/maxcodl/PaperPlay/commit/7cd46ca2ca3e64e86749055728fce1def558b0e2))

**Full changes:** [v1.21.4...v1.21.5](https://github.com/maxcodl/PaperPlay/compare/v1.21.4...v1.21.5)

## [1.21.4] - 2026-11-25

### Other changes
- Tests are back in the online build, in a job of their own ([`a5d8964`](https://github.com/maxcodl/PaperPlay/commit/a5d8964b2327e8b4690ce2d567b6f13663e9376e))
- Old DAC mode asks for a plugged in DAC once ([`6a7eb08`](https://github.com/maxcodl/PaperPlay/commit/6a7eb08846e708b91d6a2f8a82343ba907fead0a))
- Tests: the USB chain test also passes with Windows line ends ([`e00e600`](https://github.com/maxcodl/PaperPlay/commit/e00e600484b5a2e56c4c19bcda964aa0c96b06aa))
- Tests: unfaked Telegram requests are answered at once ([`b2389d8`](https://github.com/maxcodl/PaperPlay/commit/b2389d8b8a138c3dcf417bc49c7927e8fcc1c1a2))
- Settings changed on the screen no longer wait for another writer ([`02179be`](https://github.com/maxcodl/PaperPlay/commit/02179becf730ba179e1f05bc1a1f4deee28e201e))
- Pairing and network play PINs can no longer be tried out by the device that was dialled ([`d0e65f8`](https://github.com/maxcodl/PaperPlay/commit/d0e65f85b85d974218ee9e1fd00e74d3bc59face))
- Sync is blocked between different app versions, with a force button and a switch ([`329f953`](https://github.com/maxcodl/PaperPlay/commit/329f95390ca8bf8ddc4b7ab6fa05831c5812f782))
- Phone: screens read the library while something else uses it ([`f467064`](https://github.com/maxcodl/PaperPlay/commit/f4670646ee14d450300e492824d6975eaedcb726))
- Index: the library stays free while titles are compared with it ([`6725ce2`](https://github.com/maxcodl/PaperPlay/commit/6725ce2b316ec64a8802f3067922423b4bbd84df))
- USB: earbuds connected after the DAC keep the music until they are gone ([`3318cf3`](https://github.com/maxcodl/PaperPlay/commit/3318cf3f3fcf5dbc03110b17324caacf62d6ab57))
- USB: music decoded as float goes to the DAC's 24 bit setting instead of Android's mixer ([`41a2f4f`](https://github.com/maxcodl/PaperPlay/commit/41a2f4f1df966d96eff1f7e09d9774de55956e34))
- Spotify review: taking a match no longer waits on the main thread ([`7dd0830`](https://github.com/maxcodl/PaperPlay/commit/7dd0830a94d21ff555421c77ff023e84f38faed5))
- Duplicates: a smaller lossless file, another version or an unplayed better copy is no longer ticked ([`24a7e5b`](https://github.com/maxcodl/PaperPlay/commit/24a7e5bec1b87af259fcb6bddaa4c062198c76df))
- Index: only the right song counts as missing from a Spotify list, not every song with its title ([`f2af3c8`](https://github.com/maxcodl/PaperPlay/commit/f2af3c825433dca27661676b9744a7f67f66ceb2))
- USB: a DAC that is plugged in is asked for once, and allow can be tapped again after a no ([`ce9bb3d`](https://github.com/maxcodl/PaperPlay/commit/ce9bb3de29b6fdeb893c99fbfc35764724054425))
- Phone build stops when a native library is older than its source ([`fd1ff8d`](https://github.com/maxcodl/PaperPlay/commit/fd1ff8db3f398ff33a519ce78ea5e961c3760bd8))
- Song info lookups reload the library less often ([`1923e7c`](https://github.com/maxcodl/PaperPlay/commit/1923e7c0dfe112d7a1aba983a845b49d733bda1e))
- Scan: a repeated post is no longer counted as an added song ([`8e95a39`](https://github.com/maxcodl/PaperPlay/commit/8e95a391ca92a6a284a6dd63e254b6f404c58ce6))
- Basic groups: a missing post number is not taken as deleted ([`0443345`](https://github.com/maxcodl/PaperPlay/commit/044334569d40914843673b5b9605d42443e1e9ea))
- USB: song endings are no longer cut when the next song has the same format ([`d4e4cc0`](https://github.com/maxcodl/PaperPlay/commit/d4e4cc0979936293956ce0255f420f22044bbf19))
- Copying library-only songs goes on when the page is left ([`633ee5d`](https://github.com/maxcodl/PaperPlay/commit/633ee5d310436ef26de5331e9aa42770ecfe3c69))
- The next suggestion looks at recent listens only ([`290bf9b`](https://github.com/maxcodl/PaperPlay/commit/290bf9be7a6b1fda1321e3a7986b64e5ee8454fd))
- Picking a cover or profile photo no longer reads it on the main thread ([`b8a9674`](https://github.com/maxcodl/PaperPlay/commit/b8a96744a8b4f0644d93c2196edd3c94cb9b460b))
- USB: sound goes on after a fault, the permission question is asked once, play works after switching at the end ([`1b04e67`](https://github.com/maxcodl/PaperPlay/commit/1b04e67946593448e8d9f787d9567ffb6ceedff1))
- USB: a sample cut by a full buffer no longer shifts the ones after it ([`f397c51`](https://github.com/maxcodl/PaperPlay/commit/f397c510dbdbef6f3b8167d3b8fbc9848eb4bcbe))
- Backup keeps the account closed while copying it, unsent listens are kept, folder copies off the main thread ([`2dfa84a`](https://github.com/maxcodl/PaperPlay/commit/2dfa84a1be79deb4a625f5a03de0efe9fa1b0959))
- Chats page opens without reading the library on the main thread, the log copy keeps every line ([`ae26479`](https://github.com/maxcodl/PaperPlay/commit/ae26479b42c7c036ee69c0b8f94348b093bb1d5f))
- Restore and erase finish when the window is closed, choosing a backup no longer freezes ([`6667bf2`](https://github.com/maxcodl/PaperPlay/commit/6667bf2a88aacccea8cc95156f04a71edb67b137))
- PC: the window no longer redraws everything on each song, skipped songs do not block the next ([`2ab989c`](https://github.com/maxcodl/PaperPlay/commit/2ab989ca81a2f894df523fa7a1dc39d31cf0490f))
- PC package: equalizer maths and Normalise are in it, updates clean up old files ([`1404ec9`](https://github.com/maxcodl/PaperPlay/commit/1404ec9958a57e1a5f27b13b07b831731f5b3e17))
- Lyrics: busy sources are asked again, hand-picked lyrics stay; art lookups too ([`187104e`](https://github.com/maxcodl/PaperPlay/commit/187104eb59a9ab96cb923a8ad9f5f9fe31efda0e))
- Mood scan: lyrics of the right version only, songs stay unscanned when a service is busy ([`bd543ab`](https://github.com/maxcodl/PaperPlay/commit/bd543ab5b6621b2113813455e2b3c3093a95a855))
- A Spotify track matched by hand stays matched ([`638bfdc`](https://github.com/maxcodl/PaperPlay/commit/638bfdceb2b374d001c1e21a2894cd71667acadb))
- Spotify: two refreshes at once no longer end the login ([`88f5446`](https://github.com/maxcodl/PaperPlay/commit/88f5446d368a70ed1636b8fb13d5969be334a9a2))
- Duplicates page builds again ([`d899ea0`](https://github.com/maxcodl/PaperPlay/commit/d899ea0736179f596319c67a55c1fcf53d2a8a91))
- Auto filing waits for Wi-Fi or power and stops when it may not post ([`e2397f0`](https://github.com/maxcodl/PaperPlay/commit/e2397f078ce3cbdc3a501a9ef301fb22b7d45428))
- Updates: no endless install attempts, downloads go on, install works on Android 8 to 12 ([`68d5bf7`](https://github.com/maxcodl/PaperPlay/commit/68d5bf7392bd55027e3641321c8351efd77ff298))
- Duplicates page: a deleted post no longer counts as the copy that stays ([`2e47539`](https://github.com/maxcodl/PaperPlay/commit/2e47539dd72b1ff9fd1606d96722453428ab15a4))
- Closing the library waits for running work ([`5785817`](https://github.com/maxcodl/PaperPlay/commit/57858174c85f9abbac0a1c4158715c349e5ff0ce))
- A failed update install shows a message instead of crashing ([`4430876`](https://github.com/maxcodl/PaperPlay/commit/44308760788a9d157195d3076a79bb9f3448ab02))
- A cover file cut short is written again ([`f7d99c1`](https://github.com/maxcodl/PaperPlay/commit/f7d99c1e07566cfe029083e2f216844c2de0c519))
- Looking songs up again keeps changes made meanwhile, long reads are stable ([`1009e86`](https://github.com/maxcodl/PaperPlay/commit/1009e867b2b0432fe92128595cd614fc0a792701))
- Auto filing keeps the original when the new post is another file ([`403dd79`](https://github.com/maxcodl/PaperPlay/commit/403dd79b160580f120d71482f3aefafab84151d3))
- A session ended from another device can be logged in again ([`579fa10`](https://github.com/maxcodl/PaperPlay/commit/579fa10c7df38e5ea740e8b5fcd883b0037ce8cb))
- A slow upload is not sent a second time beside itself ([`1e8475e`](https://github.com/maxcodl/PaperPlay/commit/1e8475e1dcf896442b977e145386af7937ae94f3))
- Indexing: pause holds, flags wait for the end of a read, fewer library reloads while scanning ([`1d3afe9`](https://github.com/maxcodl/PaperPlay/commit/1d3afe98a27ea5d5a758f0e9f93a358c96185982))
- Previews no longer clear the song being streamed ([`e836e04`](https://github.com/maxcodl/PaperPlay/commit/e836e0494614b433593608dab96b014ca24b6c29))
- PC: library writes wait for each other instead of failing ([`be45fe4`](https://github.com/maxcodl/PaperPlay/commit/be45fe45e09dc6317e74d7e7cd79db7f8abf0bb5))
- Faked announcements no longer push saved addresses out ([`56fd05d`](https://github.com/maxcodl/PaperPlay/commit/56fd05d6de7b3dc8e2ce239f9f3d04fd0d82072a))
- Merging with a linked device keeps changes made meanwhile, refused deletions are not stored ([`4a75caa`](https://github.com/maxcodl/PaperPlay/commit/4a75caa87a8147c6cb1a4afc5a2be1fce6049719))
- New index posts no longer start a whole exchange ([`e808e14`](https://github.com/maxcodl/PaperPlay/commit/e808e140b0c858b9f37bf5c6debaeb158ec5f96b))
- Songs deleted on one device do not come back from the other ([`fde9235`](https://github.com/maxcodl/PaperPlay/commit/fde9235bb78156fd34d298c9d95920614729eab7))
- Strangers on the network can no longer make the app take big blocks of memory ([`06e2a5c`](https://github.com/maxcodl/PaperPlay/commit/06e2a5cacafe627ad4b1c2ac46cb771ef01c9372))
- First setup connects once, a corrected token is used, a slow first login goes on ([`2b972f8`](https://github.com/maxcodl/PaperPlay/commit/2b972f8379ba6c4fbfde709c2782c60b6b0851b4))
- File updates of one bot no longer touch songs of another ([`c4fb55c`](https://github.com/maxcodl/PaperPlay/commit/c4fb55c575c13aee5242af3229d7ae82a8efdd6f))
- Listening time goes to the right song when a new queue starts at the same place ([`cda0a26`](https://github.com/maxcodl/PaperPlay/commit/cda0a266258788f1e10dd47b4c25e83c1ef1c053))
- Sleep timer, jobs, scrobbling, log and mini player go on when the window is hidden ([`64b0af5`](https://github.com/maxcodl/PaperPlay/commit/64b0af503bb75bca7a3fe481861934ea7c6a4b27))
- Restore keeps listening time, EQ presets, play log and the account login ([`a3234fd`](https://github.com/maxcodl/PaperPlay/commit/a3234fda07f144aa7264eba90f09f211fec44057))
- Deleting a repeat row no longer deletes the song ([`73732b0`](https://github.com/maxcodl/PaperPlay/commit/73732b0ecdcbbfce57d3492d66442479d5afce9f))
- Recovery waits for Telegram to confirm a copy before deleting, index sync and deleted song corrections ([`fd4034c`](https://github.com/maxcodl/PaperPlay/commit/fd4034c282c54226f559ae27105c78b21b78ecf1))
- Saved index streamed, link deadlock, safe index progress, deleted songs, listening time synced between devices ([`442e19a`](https://github.com/maxcodl/PaperPlay/commit/442e19ab6779ae81433920e79eda6ab6c0ca1d42))
- Crash diagnostics developer option, readable stacks in release builds ([`8272a07`](https://github.com/maxcodl/PaperPlay/commit/8272a0791adefa468f5f7f5251289244958f42dd))

### Maintenance
- Pairing, saving and tests ([`23b6cc3`](https://github.com/maxcodl/PaperPlay/commit/23b6cc317f86f46ccae15ea91b791322cc5476e7))
- Earbuds over the DAC is decided ([`8a363da`](https://github.com/maxcodl/PaperPlay/commit/8a363da7c088ea8841e3f5e6ba02d6a4814e5cdf))
- State after the audit, DAC, database and version check ([`a0c5d7d`](https://github.com/maxcodl/PaperPlay/commit/a0c5d7d5ff0b5a3a1ecf448ed820b8ff8ffd8b4c))
- Version check for sync ([`546916e`](https://github.com/maxcodl/PaperPlay/commit/546916eb6d92198d79c692449944c1fe84cb9af6))
- Database freezes ([`487ee58`](https://github.com/maxcodl/PaperPlay/commit/487ee5888a4b4a13c660d70508ccfe90144924de))
- DAC state ([`71f4735`](https://github.com/maxcodl/PaperPlay/commit/71f47356f5d06622842e9833ea92a63f11fe4379))
- Duplicates rules ([`17cf1e3`](https://github.com/maxcodl/PaperPlay/commit/17cf1e323792e5d9744a09f8593827e97ddd7c19))
- Rebuild the native libraries before a phone build ([`6e55c47`](https://github.com/maxcodl/PaperPlay/commit/6e55c470c1effab0a3e79fef144ae28cd1da2130))
- What is left after the audit ([`45df787`](https://github.com/maxcodl/PaperPlay/commit/45df7876b1b5eb69db4cbd0d2c58038b3d4c1a86))
- What the audit fixes cover and what is left ([`defa57e`](https://github.com/maxcodl/PaperPlay/commit/defa57e2b9c58fb9d2a0c23ee9543410993c310d))
- Audit checklist and rules ([`c11358b`](https://github.com/maxcodl/PaperPlay/commit/c11358bdc3b5f9f17843635a7d3816605ef6c2aa))

**Full changes:** [v1.21.3...v1.21.4](https://github.com/maxcodl/PaperPlay/compare/v1.21.3...v1.21.4)

## [1.21.3] - 2026-11-24

### Other changes
- Checklist: desktop memory test, seek and Home button ([`9b65294`](https://github.com/maxcodl/PaperPlay/commit/9b6529491c5c8d76558cda426e76787f32682234))
- Desktop: remove the window while hidden in the tray, reuse the running services on reopen ([`832f4f8`](https://github.com/maxcodl/PaperPlay/commit/832f4f85e0bd99a14aed485e9ab3bcdc67832d19))
- Desktop top bar: Home button without a background ([`8ce44ec`](https://github.com/maxcodl/PaperPlay/commit/8ce44ec4f2b6df57bb00ca36ebd15baf315b56b5))
- Bit-perfect seek: pause, seek, reopen the device, resume (no static) ([`1265fd6`](https://github.com/maxcodl/PaperPlay/commit/1265fd68afa9bceb0a1b1fe24e60c26cda1fd2e0))

### Maintenance
- Checklist catches up with merges, fixes and tests ([`021b823`](https://github.com/maxcodl/PaperPlay/commit/021b8230da85714426581fe41bffe157ee92ce02))

**Full changes:** [v1.21.2...v1.21.3](https://github.com/maxcodl/PaperPlay/compare/v1.21.2...v1.21.3)

## [1.21.2] - 2026-11-24

### Other changes
- Tests: bring four core tests in line with current behaviour ([`59191e4`](https://github.com/maxcodl/PaperPlay/commit/59191e4a963b84907237f2bef388027bd85e2dd9))
- Removed index chats sync to linked devices; no account reading without a login ([`d7db306`](https://github.com/maxcodl/PaperPlay/commit/d7db30604e1628e1ffdb6e670c294dceaafd3855))

**Full changes:** [v1.21.1...v1.21.2](https://github.com/maxcodl/PaperPlay/compare/v1.21.1...v1.21.2)

## [1.21.1] - 2026-11-24

### Other changes
- LAN address book: skip the pref write when nothing changed ([`2e0f074`](https://github.com/maxcodl/PaperPlay/commit/2e0f0744bcbba6637dfda068a079e2654ffebdf5))

**Full changes:** [v1.21.0...v1.21.1](https://github.com/maxcodl/PaperPlay/compare/v1.21.0...v1.21.1)

## [1.21.0] - 2026-11-24

### Added
- Add modern full-screen player UI with configurable backdrop blur ([`f2123c5`](https://github.com/maxcodl/PaperPlay/commit/f2123c50e8096aee8d8f58dbe52c86c1d0073e7a))

### Other changes
- Profile listening card: two columns on wide windows ([`30ca672`](https://github.com/maxcodl/PaperPlay/commit/30ca6727d666a3a8edd153d1bacd38aba60dceda))

**Full changes:** [v1.20.1...v1.21.0](https://github.com/maxcodl/PaperPlay/compare/v1.20.1...v1.21.0)

## [1.20.1] - 2026-11-24

### Other changes
- Playlist match: a radio edit tag after a dash matches the bracket forms ([`b17ddce`](https://github.com/maxcodl/PaperPlay/commit/b17ddcef498e8a1be01f08e183bb86efc502490b))
- Lyrics controls grouped on the left, slimmer chips ([`5e25164`](https://github.com/maxcodl/PaperPlay/commit/5e25164b76abacf2fdf790a81ca4c8e6900e6761))
- Profile stats row in the identity card, tighter listening card, themed seek bar option, Home next to Back, reopen output after fast seeks ([`4569f11`](https://github.com/maxcodl/PaperPlay/commit/4569f112385b4abbe6c6f6da5f6daa5a6557cb42))

### Maintenance
- Checklist note for downloadable player skins ([`63cd17d`](https://github.com/maxcodl/PaperPlay/commit/63cd17d3b4531ef31147b58d768cff90b26b0b60))

**Full changes:** [v1.20.0...v1.20.1](https://github.com/maxcodl/PaperPlay/compare/v1.20.0...v1.20.1)

## [1.20.0] - 2026-11-24

### Added
- Redesign lyrics view with full-screen support and multi-source pairing ([`2d65194`](https://github.com/maxcodl/PaperPlay/commit/2d6519436396ddfc816b9f14acb1468bf7daa7b9))

### Fixed
- Optimize usb audio device claiming, timeouts, and error handling policies ([`0caee5f`](https://github.com/maxcodl/PaperPlay/commit/0caee5fad6e69b6053a1590d0c608611ece1c51b))

### Other changes
- Profile listening dashboard with streak, heatmap, week, top of month; remove desktop top search box ([`56c92d4`](https://github.com/maxcodl/PaperPlay/commit/56c92d4c5b0983e40bf0e072d6187e5325f12e12))

### Maintenance
- Checklist for the Profile dashboard ([`965842a`](https://github.com/maxcodl/PaperPlay/commit/965842ada3c1e2251365b1319429d96d5f02417b))
- Checklist for search, settings search, auto copy and PR 15 ([`8220aa5`](https://github.com/maxcodl/PaperPlay/commit/8220aa5e32ad0f7d36092cb1d373ecda29b0f8df))

**Full changes:** [v1.19.0...v1.20.0](https://github.com/maxcodl/PaperPlay/compare/v1.19.0...v1.20.0)

## [1.19.0] - 2026-11-23

### Added
- Add UAC 1.0 composite DAC support and rate-setup hardening ([`9b52c14`](https://github.com/maxcodl/PaperPlay/commit/9b52c14aa861b0003016987d3699d7333d97419c))

**Full changes:** [v1.18.1...v1.19.0](https://github.com/maxcodl/PaperPlay/compare/v1.18.1...v1.19.0)

## [1.18.1] - 2026-11-23

### Fixed
- Copying songs from the index on its own is off until it is switched on ([`35774b4`](https://github.com/maxcodl/PaperPlay/commit/35774b469e58f3d57cd9a892b8847d7150d8db0e))

**Full changes:** [v1.18.0...v1.18.1](https://github.com/maxcodl/PaperPlay/compare/v1.18.0...v1.18.1)

## [1.18.0] - 2026-11-23

### Added
- A settings search result scrolls to its option and flashes it ([`8affbb0`](https://github.com/maxcodl/PaperPlay/commit/8affbb0296a7febc6362d334ca453747d52bd14d))

**Full changes:** [v1.17.0...v1.18.0](https://github.com/maxcodl/PaperPlay/compare/v1.17.0...v1.18.0)

## [1.17.0] - 2026-11-23

### Added
- Settings search also finds options inside pages ([`dc90f51`](https://github.com/maxcodl/PaperPlay/commit/dc90f5163a244871c22cd5bfbeb2b68c79ecf35e))

**Full changes:** [v1.16.0...v1.17.0](https://github.com/maxcodl/PaperPlay/compare/v1.16.0...v1.17.0)

## [1.16.0] - 2026-11-23

### Added
- Indexed songs without a saved cover show one read from Telegram, kept in memory only ([`4a83b89`](https://github.com/maxcodl/PaperPlay/commit/4a83b89e27cd37a2387e1b9f8af59b13f78de6d8))

### Fixed
- Search results stay on screen when the full player is closed ([`3df25df`](https://github.com/maxcodl/PaperPlay/commit/3df25dff5752505ae60ff5675ca6f5733d0a801d))
- The search text stays when the full player is closed ([`2c517a4`](https://github.com/maxcodl/PaperPlay/commit/2c517a4cc5af804979905905e95a87deb879c35d))

**Full changes:** [v1.15.0...v1.16.0](https://github.com/maxcodl/PaperPlay/compare/v1.15.0...v1.16.0)

## [1.15.0] - 2026-11-23

### Improved
- Less CPU while playing ([`a91ec3e`](https://github.com/maxcodl/PaperPlay/commit/a91ec3ecd2e9a88d4f6314d0c99de503e67ea09b))

### Added
- Play indexed songs without adding them, copy from the player, thumbnails and word search in the index ([`d72551e`](https://github.com/maxcodl/PaperPlay/commit/d72551ec04f8a6f27a18e95dab18d54583c0b198))
- Storage page shows what is on the device, shrink covers ([`05080d6`](https://github.com/maxcodl/PaperPlay/commit/05080d6c4c6b407487e5deb55050e8e9ac9465bd))
- 31-band parametric EQ, offline AutoEQ FTS5 DB, and Android full-screen EQ page ([`6ab15ca`](https://github.com/maxcodl/PaperPlay/commit/6ab15cab30daf540d836c2a54d5c37f95cf8b1da))
- Add screen-off ISO packet, jitter, scheduling, and power telemetry ([`4f6aae1`](https://github.com/maxcodl/PaperPlay/commit/4f6aae1fe583b169739a657f3a22c8a29e651609))

### Fixed
- Installer overwrites read-only files ([`4e8bcbb`](https://github.com/maxcodl/PaperPlay/commit/4e8bcbb1d985f563636ef9d48186440a02702b62))
- Restore the in-app change log page the About merge dropped ([`ba096da`](https://github.com/maxcodl/PaperPlay/commit/ba096dafea47e415e856382deeff7bcb95aba9a1))
- Persist and restore playback session state with position clamping ([`e46bf26`](https://github.com/maxcodl/PaperPlay/commit/e46bf26c446084540f9ffefe32280188c1d90d13))
- Format release notes and add in-app changelog page ([`0312f83`](https://github.com/maxcodl/PaperPlay/commit/0312f8313e75c5876fff4ac149b1986f4037d2d1))
- Stable release is not skipped when beta tagged the same commit first ([`8e2210a`](https://github.com/maxcodl/PaperPlay/commit/8e2210ab6e4ec72492c0d3a2fc702ab474edf86b))
- Desktop storage total measures only the app's folder ([`ff0fa35`](https://github.com/maxcodl/PaperPlay/commit/ff0fa3583950986704fb26e98b31013c2f08e9fe))
- Standby previous and next use the player's icons ([`11ab4f0`](https://github.com/maxcodl/PaperPlay/commit/11ab4f067b91db0458dfdfd0d016bd14418e49e1))
- Visualizer follows the music with the engine off ([`acbb021`](https://github.com/maxcodl/PaperPlay/commit/acbb021b1dbcde379b54e52674a8cf1fc0384367))
- Synced folders send songs added while the app runs ([`72b7431`](https://github.com/maxcodl/PaperPlay/commit/72b7431c9db9b57ad86478d41c941edbbc422606))
- Cache limit covers every Telegram store and actually frees space ([`11a7b15`](https://github.com/maxcodl/PaperPlay/commit/11a7b15a5e50182f9fabd6e5ab114fd39a133663))
- Harden screen-off scheduling, adaptive URB cushion, wakelocks, and soak harness ([`55dfdab`](https://github.com/maxcodl/PaperPlay/commit/55dfdab1732440848161992aa07ccc58ec3accfa))

### Maintenance
- Index preview and per-device bot reach in the checklist ([`297a9fe`](https://github.com/maxcodl/PaperPlay/commit/297a9fef15b8290c0b609302e836a89f3fea3cc1))
- Desktop test still to do ([`ee2e0b6`](https://github.com/maxcodl/PaperPlay/commit/ee2e0b6d996b9fade011e311f07e7bea0c846df0))
- Storage, battery, synced folders and visualizer ([`f45457e`](https://github.com/maxcodl/PaperPlay/commit/f45457e22dd3ca044ac5eee1e81fbe8fc31dd28f))

**Full changes:** [v1.14.1...v1.15.0](https://github.com/maxcodl/PaperPlay/compare/v1.14.1...v1.15.0)

## [1.14.1] - 2026-11-23

### Fixed
- The cover file check reads two columns and survives a read during a delete, which crashed the app ([`f997fad`](https://github.com/maxcodl/PaperPlay/commit/f997fadb826750181705669a2e3ee3ac82a50298))
- A duplicate delete batch that hits an error fails its posts and logs where, instead of crashing the app ([`b97eb75`](https://github.com/maxcodl/PaperPlay/commit/b97eb753ff8cfa419f5f184d20c674856a93e480))

### Other changes
- Delete: duplicate posts go at about 2 a second ([`b851de8`](https://github.com/maxcodl/PaperPlay/commit/b851de899233b984b306cd893d8bd9316b6d1f3b))

**Full changes:** [v1.14.0...v1.14.1](https://github.com/maxcodl/PaperPlay/compare/v1.14.0...v1.14.1)

## [1.14.0] - 2026-11-23

### Added
- Re-sending a song shows its download and upload progress and speed, and keeps the file until the upload ends; back arrow turns as a page opens ([`ac8206c`](https://github.com/maxcodl/PaperPlay/commit/ac8206cec687bb6e7a9be16b7c80fd4bafa77624))

### Fixed
- A refused copy says whether the chat restricts saving or what Telegram answered ([`9c2460e`](https://github.com/maxcodl/PaperPlay/commit/9c2460e0ee7616a47dd7c8c1047e394a32a8e355))
- A chat that blocks copying fails the rest of its songs at once; the copy shows why and logs an early stop ([`9e9d3d4`](https://github.com/maxcodl/PaperPlay/commit/9e9d3d4c52343e15fbb202a1f2d6dc6f87570a18))
- Copying from a chat that blocks it no longer downloads and re-uploads unless turned on ([`3bc246d`](https://github.com/maxcodl/PaperPlay/commit/3bc246d1595ab22ed29ea29b434661cf970dbce0))

**Full changes:** [v1.13.0...v1.14.0](https://github.com/maxcodl/PaperPlay/compare/v1.13.0...v1.14.0)

## [1.13.0] - 2026-11-23

### Improved
- Chat pages load from the index a page at a time; pause holds across restarts; posts keep their cover; chats keep their join links ([`47c3ca1`](https://github.com/maxcodl/PaperPlay/commit/47c3ca18d6b1a2a0a2aba151f7d8f75c1c00809c))

### Added
- Indexed chats in the library and search; copying runs as a task that can be paused and stopped ([`778d07b`](https://github.com/maxcodl/PaperPlay/commit/778d07b905ed807403d357c819e20619625b006d))
- Linked devices share library rows and the chat index; the PC reads for the phone; pause holds on both ([`c04905d`](https://github.com/maxcodl/PaperPlay/commit/c04905dc94d66402cabee607846a11d6517f14a0))
- Export and import the chat index as a file, with join links; an app backup imports too ([`ee9933f`](https://github.com/maxcodl/PaperPlay/commit/ee9933f15f8e7a4ba4917af06ab455471470c360))
- Backups carry the chat index and a restore never loses it; index stored with links, counts and library flags ([`5550a7d`](https://github.com/maxcodl/PaperPlay/commit/5550a7d77ff822c27fbf091ae82f8cd028ffec3d))
- Songs the bot can't reach show a red robot instead of being greyed out ([`d8a40ed`](https://github.com/maxcodl/PaperPlay/commit/d8a40edd5dfcd6293c6ca611bbf41f6e05848a0a))

### Fixed
- A deletion record from another device is not applied to songs still posted in the main chat ([`91e5c4d`](https://github.com/maxcodl/PaperPlay/commit/91e5c4d68cb1dc0d518359f9adc695c70d5e0b31))
- Songs whose post is gone from a fully read chat leave the library; a deletion whose post is still in the main chat no longer blocks sync ([`4de5b3e`](https://github.com/maxcodl/PaperPlay/commit/4de5b3e7c57b54779e136027865d1b000459af5b))
- Copying a song leaves the source post's caption behind ([`36e2cd3`](https://github.com/maxcodl/PaperPlay/commit/36e2cd31a9f782181a69f4b5fa1999bb8bf43873))
- Saving the index to Saved Messages no longer parses it back into memory ([`7a64f27`](https://github.com/maxcodl/PaperPlay/commit/7a64f27ca536ed24e6f7c5db767a5f38279c193a))
- Songs named Song - Artist get their artist back, checked after every scan ([`d822c16`](https://github.com/maxcodl/PaperPlay/commit/d822c16b69d4bc3ce7f5c55eccb8c22a3bc7c2ee))
- Readable update notes, buttons above them, device chips on their own row ([`0b22f1b`](https://github.com/maxcodl/PaperPlay/commit/0b22f1b6921525d30d82e6fba29c19d5a7b526f9))

**Full changes:** [v1.12.0...v1.13.0](https://github.com/maxcodl/PaperPlay/compare/v1.12.0...v1.13.0)

## [1.12.0] - 2026-11-22

### Added
- Storage page shows what is on the device, shrink covers ([`de2e981`](https://github.com/maxcodl/PaperPlay/commit/de2e981220fde0dcf534fb2803c5c032610e72be))

### Fixed
- Stable release is not skipped when beta tagged the same commit first ([`9944942`](https://github.com/maxcodl/PaperPlay/commit/9944942e78461b0ed337db9190a52e4aacc14e62))
- Desktop storage total measures only the app's folder ([`a131a6b`](https://github.com/maxcodl/PaperPlay/commit/a131a6b06aaddc62a719e3759118defaaa23db5f))
- Standby previous and next use the player's icons ([`56a5010`](https://github.com/maxcodl/PaperPlay/commit/56a5010f57d4d9ae2ecd83bae0416f0bf40cb545))
- Visualizer follows the music with the engine off ([`db44b7f`](https://github.com/maxcodl/PaperPlay/commit/db44b7f45c42a662ecfabee1bcd6ee4590565e58))
- Synced folders send songs added while the app runs ([`dcba616`](https://github.com/maxcodl/PaperPlay/commit/dcba6169cf46b6ade1dad4a6b67a812256449b9f))
- Cache limit covers every Telegram store and actually frees space ([`e970526`](https://github.com/maxcodl/PaperPlay/commit/e970526ad7ab7a3132dd6cf1a878ac6f09beb9dc))

### Improved
- Less CPU while playing ([`6e557df`](https://github.com/maxcodl/PaperPlay/commit/6e557df89b3b810882a7c6602bf79a4133c83404))

### Documentation
- Desktop test still to do ([`0abea9a`](https://github.com/maxcodl/PaperPlay/commit/0abea9a715f562641f75bb74016b8ca3c41262c7))
- Storage, battery, synced folders and visualizer ([`45687de`](https://github.com/maxcodl/PaperPlay/commit/45687de94e54bd3b1ddec7a8afd023e3e4f27a10))

**Full changes:** [v1.11.0...v1.12.0](https://github.com/maxcodl/PaperPlay/compare/v1.11.0...v1.12.0)

## [1.11.0] - 2026-11-22

### Added
- Add Aurora Wave style seekbar with live settings preview ([`77b1175`](https://github.com/maxcodl/PaperPlay/commit/77b1175737864569d5f9384d37964bcc43a24704))

### Fixed
- Update AuroraSeek behavior ([`2576771`](https://github.com/maxcodl/PaperPlay/commit/2576771db6d51bd91c2f40913f43752669e5a7d2))
- Add shutdown hook and graceful services cleanup on exit ([`7ecd60e`](https://github.com/maxcodl/PaperPlay/commit/7ecd60e4e24f7805608c10f5395264eac5cb43f7))
- Handle unshifted TDLib forum topic IDs and repair legacy data ([`160556a`](https://github.com/maxcodl/PaperPlay/commit/160556af824148a13155ea18c0669f0e01ebe2fa))
- Correct mouse back button mapping for Linux desktop X11 ([`95aca55`](https://github.com/maxcodl/PaperPlay/commit/95aca550124fa3a1f58d4fe6481cad98fc84730b))
- Dynamically strip foreign natives based on host OS ([`f2d8373`](https://github.com/maxcodl/PaperPlay/commit/f2d837315394928340e95218bc2148413ca49858))
- Implement safe usb interface claim lifecycle with tests ([`eb12d72`](https://github.com/maxcodl/PaperPlay/commit/eb12d72c03a5798f24c0d282a614df12d6229fd9))
- Prevent race conditions and invalid pointers in ring buffer clear and read operations ([`d3f5f41`](https://github.com/maxcodl/PaperPlay/commit/d3f5f412ad2a9354567c1ac124105b5a99ef20f3))
- Defer USB transfer deallocation until completion callback during active cancellation ([`0a937a3`](https://github.com/maxcodl/PaperPlay/commit/0a937a374f1311363a231b12a428b75f7167c47f))

**Full changes:** [v1.10.0...v1.11.0](https://github.com/maxcodl/PaperPlay/compare/v1.10.0...v1.11.0)

## [1.10.0] - 2026-11-22

### Added
- Harden USB bit-perfect session lifecycle and enable unified path ([`94bb91a`](https://github.com/maxcodl/PaperPlay/commit/94bb91a5d7a1387781905aa6e505e7f536ae8067))
- Add unified bit-perfect model, evaluator, prefs, and engine contracts ([`8fd32e5`](https://github.com/maxcodl/PaperPlay/commit/8fd32e53e28c179fd670e2cf7d4de3ac4a78b980))
- Add USB direct exclusive audio playback with UAC 2.0 support ([`b23877a`](https://github.com/maxcodl/PaperPlay/commit/b23877a1d46e6236da322f40e559c8d2daff99e8))
- Synced lyrics look with Sync pill, desktop top bar with profile menu, private session ([`c680477`](https://github.com/maxcodl/PaperPlay/commit/c68047784cf59fb5c52a0bb7e44fb91c44b03063))
- Send the queue to another device, Move, cleaner output pill ([`f2c2949`](https://github.com/maxcodl/PaperPlay/commit/f2c2949f1a8a788134c27414f4347bf77a61d710))
- Keep playing related songs when a list ends, landscape standby; fix seek static, device reconnect loop, recents at 30 seconds, visualizer ([`7cb05e6`](https://github.com/maxcodl/PaperPlay/commit/7cb05e66ac856bc5a888677405290b890d55a264))

### Documentation
- README, CHECKLIST and AGENTS for devices, autoplay, recents, lyrics, top bar ([`66ed999`](https://github.com/maxcodl/PaperPlay/commit/66ed99932199b9b2c078f15fa74b2d8f35bcec6a))

**Full changes:** [v1.9.12...v1.10.0](https://github.com/maxcodl/PaperPlay/compare/v1.9.12...v1.10.0)

## [1.9.12] - 2026-11-19

### Documentation
- Session status, covers rules, handover rule ([`2d45f7a`](https://github.com/maxcodl/PaperPlay/commit/2d45f7a1de6b3a1b7197afa028de717097d314a9))

### Other changes
- Mixes: build Home mixes from the recommender (sound groups, right now, new to you, ordered to flow) and remove the old mood mixer ([`c191557`](https://github.com/maxcodl/PaperPlay/commit/c191557623dc3123edc37149271b1511cd4508eb))
- Covers: remove cover files no song uses any more ([`fd53759`](https://github.com/maxcodl/PaperPlay/commit/fd53759877d24347de46554f798c296b4bfd7e5d))
- Recs: log every listen with how much was heard, and a recommender that learns from them ([`6a182d5`](https://github.com/maxcodl/PaperPlay/commit/6a182d57398cb609067b405e914fa542722de2d5))
- Covers: saved at display size, one shared file per picture, existing covers packed once in the background ([`1a3757e`](https://github.com/maxcodl/PaperPlay/commit/1a3757eae9c82c218cf731cc42b85ad9b20491e4))
- Recs: measure each song's sound (tempo, key, loudness, timbre) in the Rust engine on the phone ([`eeb75b7`](https://github.com/maxcodl/PaperPlay/commit/eeb75b7cdc4a62f2b8aa31acf779b8657ae0abb1))
- Cache: limit and clear also cover the account's and extra bots' downloads and half-finished files ([`7847eb4`](https://github.com/maxcodl/PaperPlay/commit/7847eb4958a9e466316ee2ef03a1961255cd00b5))
- Desktop: stereo width and crossfeed in the mpv engine, shown on the PC equalizer page ([`d0234fd`](https://github.com/maxcodl/PaperPlay/commit/d0234fd37dab3ec5c12872ecc11c8bd266c492a1))
- Lyrics: closest-length timed version first, choose the lyrics writing ([`64a6abe`](https://github.com/maxcodl/PaperPlay/commit/64a6abe28e5cb923ad64e59cd2c230046085a463))
- Settings: keep running in the background switch on desktop ([`194b81a`](https://github.com/maxcodl/PaperPlay/commit/194b81a43fe708e93cb4b164940d85e5511c1c16))
- Desktop: option to quit on close instead of the tray; upload skip matches names ignoring case and logs why ([`6e801dc`](https://github.com/maxcodl/PaperPlay/commit/6e801dcad6f1362cf369934ac293ea352c830363))
- Search: 'title by artist' finds the song ([`d90f6e6`](https://github.com/maxcodl/PaperPlay/commit/d90f6e63d3461e834a97d704e06fefca533c0d2f))
- Mark a song as recently played after 5 seconds, not when it stops ([`702ad01`](https://github.com/maxcodl/PaperPlay/commit/702ad013e4f1199ed61aed54750415c2d29145a2))
- Desktop: Listening bit-perfect row is the same switch as the equalizer dialog's ([`67fdb40`](https://github.com/maxcodl/PaperPlay/commit/67fdb40258ec0d62c86e3d0a1dfb93b353bd34bd))

**Full changes:** [v1.9.11...v1.9.12](https://github.com/maxcodl/PaperPlay/compare/v1.9.11...v1.9.12)

## [1.9.11] - 2026-11-19

### Other changes
- Ui: nicer toasts and desktop placement, solid heart by the song name and in Made by, main bot label ([`31e5639`](https://github.com/maxcodl/PaperPlay/commit/31e5639c665f6745ae91ee643dc86fe1c62251f7))
- Desktop: folder picker returns the path through a UTF-8 file and logs how the dialog ended ([`e36bb53`](https://github.com/maxcodl/PaperPlay/commit/e36bb534d9daac6792df8803996e6f9d8ff5f0ae))

**Full changes:** [v1.9.10...v1.9.11](https://github.com/maxcodl/PaperPlay/compare/v1.9.10...v1.9.11)

## [1.9.10] - 2026-11-19

### Other changes
- Ui: cover outline in pure black or white, card radius matches cover radius plus padding ([`549d452`](https://github.com/maxcodl/PaperPlay/commit/549d452f0b5596342a2db0814efcd9a64d443eb2))
- Cache: clearing the cache also clears audio the own account downloaded ([`09667b6`](https://github.com/maxcodl/PaperPlay/commit/09667b663b53a81c83abb2ee4ee99af11af39a8a))

**Full changes:** [v1.9.9...v1.9.10](https://github.com/maxcodl/PaperPlay/compare/v1.9.9...v1.9.10)

## [1.9.9] - 2026-11-19

### Other changes
- Desktop: folder picker logs why the Windows dialog failed and falls back to Java's chooser ([`8ed27cf`](https://github.com/maxcodl/PaperPlay/commit/8ed27cf2b585379d9b8471d9d6df9c12de0009fb))
- Ui: guard two more list keys against repeats ([`f8b0488`](https://github.com/maxcodl/PaperPlay/commit/f8b0488b5b3c7fc6925f7d27b006a32137f3dfb4))
- Scan: the account scan of the main chat now does a full read so missing songs are added and gone ones pruned ([`3bd8b2c`](https://github.com/maxcodl/PaperPlay/commit/3bd8b2c19839c6b75370fb9dceb9a59637f0e68a))
- Duplicates: one row per post, random tile covers, connecting notice once per run ([`541df9b`](https://github.com/maxcodl/PaperPlay/commit/541df9b1d760214d462c2864d2f60cfc50fe9aeb))
- Duplicates: unique list keys per group, fixes crash when a post is in two groups ([`c35026b`](https://github.com/maxcodl/PaperPlay/commit/c35026b670d1e3ad6ab2ff140f1b1556569980b7))

**Full changes:** [v1.9.8...v1.9.9](https://github.com/maxcodl/PaperPlay/compare/v1.9.8...v1.9.9)

## [1.9.8] - 2026-11-18

### Other changes
- Checklist: settings pages and stray songs ([`3bf3272`](https://github.com/maxcodl/PaperPlay/commit/3bf32729b91de19bd5a2594f1bf05ebb8eb08d3b))
- Settings: rows keep icons and trailing content, Library and Telegram pages in cards, Clear deleted songs ([`803183b`](https://github.com/maxcodl/PaperPlay/commit/803183b241d818742233980c4a247aef271c274d))
- Backend: clear deleted songs, clearer message when nothing needs copying ([`7b1c72e`](https://github.com/maxcodl/PaperPlay/commit/7b1c72e0471924c4f09c3a814ec9b1be6349fb4f))
- Index: copy posts again that no bot can read, clear library-only songs whose post was deleted ([`1607537`](https://github.com/maxcodl/PaperPlay/commit/16075379ff81b9c22c80920682f6d23c81fbfd55))
- Readme: chat index, copying and songs the bot can't read ([`30450bd`](https://github.com/maxcodl/PaperPlay/commit/30450bdde814aa5beefbfd25a66ab182b3e8dc55))
- Checklist: chat index and copying ([`847ac13`](https://github.com/maxcodl/PaperPlay/commit/847ac134de29ed53459c1f9e21162cb1a09154e7))
- Library: copy picked songs to the chat, select songs the bot can't read ([`023dcbd`](https://github.com/maxcodl/PaperPlay/commit/023dcbdcf17ffb1c368521835992e382af01adac))
- Chats page: details, open and remove, pause and resume, copy speed, background indexing, + for Spotify matches ([`2be241f`](https://github.com/maxcodl/PaperPlay/commit/2be241f3453552dfe9baf8dbfc87f61e9f941d4e))
- Index: resumes stopped reads, matches the whole library, copies into the main chat with a fallback, library-only songs move to their post ([`986161f`](https://github.com/maxcodl/PaperPlay/commit/986161f60601ba26112b69924c99a5a267654762))
- Notifications: the first running task is the service notification, no standing card, service stops 20 s after work ([`d72c820`](https://github.com/maxcodl/PaperPlay/commit/d72c820bd3b1afd273baf86928c988dc05c81043))
- Checklist: uploads, names and the desktop layout ([`7ab5616`](https://github.com/maxcodl/PaperPlay/commit/7ab56168edbd128e8088ea234235ecd528483a63))
- Desktop: the now playing view keeps the chosen background instead of a cover colour wash ([`83241f3`](https://github.com/maxcodl/PaperPlay/commit/83241f37244bb8960252f65b840acadba2a5ce74))
- Desktop: room for the now playing panel is kept from the first frame so the page does not re-lay out ([`756bd7b`](https://github.com/maxcodl/PaperPlay/commit/756bd7b8526fc9b5114754af531be6ccb55162e6))

**Full changes:** [v1.9.7...v1.9.8](https://github.com/maxcodl/PaperPlay/compare/v1.9.7...v1.9.8)

## [1.9.7] - 2026-11-18

### Fixed
- Adjust bitmap size and update blur handling in CoverBlurLayer ([`d71007c`](https://github.com/maxcodl/PaperPlay/commit/d71007ca4afa8d28f14e212e9963a5e957d79d4b))

**Full changes:** [v1.9.6...v1.9.7](https://github.com/maxcodl/PaperPlay/compare/v1.9.6...v1.9.7)

## [1.9.6] - 2026-11-18

### Other changes
- Upload: title and artist come from the file's own tags; the sending bot owns the new song ([`80aeb0b`](https://github.com/maxcodl/PaperPlay/commit/80aeb0b7b4c2f86b429b5141a78c1173f5b4c742))
- Names: Song - Artist file names are swapped back using the artists the library already knows ([`64ca4b4`](https://github.com/maxcodl/PaperPlay/commit/64ca4b4a3fc43a43bb7441eb39aa096cd4fc4d6e))
- Agents: audio engine layout, tests, clicks, headroom and the path for a new setting ([`16d573f`](https://github.com/maxcodl/PaperPlay/commit/16d573f5fb2a42143d58048b383d5a97b2bdeaf1))
- Engine: settings per output, dynamic bass, de-esser and crossfeed; checklist ([`7491b9d`](https://github.com/maxcodl/PaperPlay/commit/7491b9d0452db7f1539d0ebaacbab7fcd80ea90a))
- Agents: rules for wrong tags and checking real data ([`16b39e0`](https://github.com/maxcodl/PaperPlay/commit/16b39e0ae4d451ac96027b69444d400f2a034f84))
- Agents: measure speed claims, phone and Telegram test rules, line endings, stop builds you started ([`a5a65fa`](https://github.com/maxcodl/PaperPlay/commit/a5a65fa89b330e04f93e39e353dfad573ec1cb60))
- Readme: Home animation setting, old posts need the account to delete ([`a456659`](https://github.com/maxcodl/PaperPlay/commit/a4566599ea47da5a87bbc9169b17353d99c6b72f))
- Agents: compile after install, bots delete only recent posts, composition and animation rules ([`185b40d`](https://github.com/maxcodl/PaperPlay/commit/185b40d1e1325b2d6f95f6497cc70b3173797ef8))
- Checklist: deletes and duplicates, start-up and Home, notifications (18 Nov) ([`40d187c`](https://github.com/maxcodl/PaperPlay/commit/40d187cd6805b8c62a42722fc9b0ce510f838900))
- Checklist: swapped names and the blank notification ([`4981d7f`](https://github.com/maxcodl/PaperPlay/commit/4981d7f240359a2a8239a20ef772c164c5b446c8))
- Engine: earphone correction (AutoEq parametric) on the phone, engine extras in the player equalizer ([`59c404a`](https://github.com/maxcodl/PaperPlay/commit/59c404a69c88927741d0e96e178a82a7f1e5ae51))
- Engine: bass keeps its rumble with less boom, stereo width above the bass, clearer bass and vocal presets ([`c8669da`](https://github.com/maxcodl/PaperPlay/commit/c8669da8611824f132e5b26b77087b02ed744f39))
- Engine: smooth changes, true-peak ceiling, held bass limiter, exact level mode, level-matched A/B ([`af1374e`](https://github.com/maxcodl/PaperPlay/commit/af1374e95f51416ed4e66b387f9ac02ac7e7ce02))
- Notifications: the service's own notification no longer counts running tasks ([`59213a7`](https://github.com/maxcodl/PaperPlay/commit/59213a79c8d723ff3ed298b8688fa373b92e5b5b))
- Media notification: posted ungrouped so the shade does not draw it as an empty card ([`6e7eb06`](https://github.com/maxcodl/PaperPlay/commit/6e7eb06597690517c1557edc8e0ef665af0d4c4d))
- Home animation: no tilt (it re-uploaded every cover each frame) and fade per piece ([`bc557cb`](https://github.com/maxcodl/PaperPlay/commit/bc557cb63e9322fecfba486b3ec6d315546e93bd))
- Home: waits for its data before animating in, no spinner at start, second background deferred; setting to turn the home animation off ([`330a4d4`](https://github.com/maxcodl/PaperPlay/commit/330a4d43180c87a34c70dbb1fc0731d4b786e692))
- Home: no placeholders, the animation waits for the first frames; the saved page loads beside the backend with one query ([`5af36f1`](https://github.com/maxcodl/PaperPlay/commit/5af36f1332bad5496bbb52f02895b9ac2fea6af5))
- Names: swapped title and artist tags are fixed, repair runs again ([`2cc4e2d`](https://github.com/maxcodl/PaperPlay/commit/2cc4e2d2f29672579f20fa7b69eee91e6ea86889))
- Home: placeholders leave at once when the fly-in starts; the first covers no longer wait for the busy main thread ([`4373f9e`](https://github.com/maxcodl/PaperPlay/commit/4373f9e81a7433901513b2ec28e1f4e0bc624db5))
- Home: wide windows get fixed-width tiles beside a compact recently played row; covers are scaled to the asked size and pre-uploaded off the main thread ([`e4d48d2`](https://github.com/maxcodl/PaperPlay/commit/e4d48d20689c77e5981843543f5858438fc96c6a))
- Home: last launch's page is drawn at once with its covers; songs, albums and artists are built only when shown; tiles and cards fly in at start ([`e2e2275`](https://github.com/maxcodl/PaperPlay/commit/e2e227562236d332cd6b187b37fd329ee1d91043))
- Home: the plan no longer waits for the whole library or restarts for weather and taste settings ([`8c1b3db`](https://github.com/maxcodl/PaperPlay/commit/8c1b3dbe7e325aebfed5fecd49f18887a21c929c))
- Startup: home plan no longer restarts when the scan or covers begin; warm the library and home flows early; update: skip saves the release shown ([`60e9259`](https://github.com/maxcodl/PaperPlay/commit/60e92591d17f3f10309f3ca409f8a9923a5be15d))
- Home: topic lists built off the main thread, cover queue no longer redraws the shell; duplicates: notice for posts only the account can delete ([`f8df3d6`](https://github.com/maxcodl/PaperPlay/commit/f8df3d6898dda6e704ab4388885571582d735f02))
- Update: download has timeouts and retries a connect timeout; desktop no longer caches the first dead GitHub address ([`59b2081`](https://github.com/maxcodl/PaperPlay/commit/59b2081b90fac54378ec2e96dfb55f1cab1a7ca2))

**Full changes:** [v1.9.5...v1.9.6](https://github.com/maxcodl/PaperPlay/compare/v1.9.5...v1.9.6)

## [1.9.5] - 2026-11-17

### Improved
- Keyed shelves and queue, idle polling gated, no right-click handler on phone ([`aacd1f7`](https://github.com/maxcodl/PaperPlay/commit/aacd1f756faf9e1ace056d214309c6a09586b914))

### Other changes
- Delete: posts older than 48 hours are not tried through bots; the error says to log in the account ([`687eff2`](https://github.com/maxcodl/PaperPlay/commit/687eff265eb293db240c32789208e94a71c1aec8))
- Ignore the local secrets folder ([`a3c293e`](https://github.com/maxcodl/PaperPlay/commit/a3c293efe9e059957b82a371b8ccd86814d524ed))
- Notifications: the activity line is not shown when it repeats another task ([`2e90a70`](https://github.com/maxcodl/PaperPlay/commit/2e90a703d4301e4802619957efbb958cede8536d))
- Glass: nav bar blurs the page colour too; duplicates: bot names, no stray @, refresh drops posts every bot cannot see ([`f10ade3`](https://github.com/maxcodl/PaperPlay/commit/f10ade395e694be2d4bc1e51414785c4c0722d0c))
- Duplicates: each post shows the bot the library holds it under, and the delete log says which bot was tried for each post ([`87d65cb`](https://github.com/maxcodl/PaperPlay/commit/87d65cb8091f70d9418afbbbb461d93adffcd6f9))
- Duplicates: the post text shares the row so the menu button is never pushed off ([`0499d93`](https://github.com/maxcodl/PaperPlay/commit/0499d937e915fb7518d67023519a552603ec0060))
- Delete: posts every bot says are not found are treated as gone; duplicates page rows get a menu to open the post in Telegram ([`f91235d`](https://github.com/maxcodl/PaperPlay/commit/f91235da6cd8fe6bf7071884d63b3e113b42deb6))
- Delete: the owning bot deletes its own posts, keeper check only with the account logged in, rights diagnosed in the log; Tasks row counts running tasks ([`2d996bb`](https://github.com/maxcodl/PaperPlay/commit/2d996bb3261d3a92fe444fb4e1883d8abd3f30c5))
- Names: split Song - Version - Artist files correctly at upload and scan, and repair the songs already split wrong ([`0d978f3`](https://github.com/maxcodl/PaperPlay/commit/0d978f3dc2d275e8c645f243c84a8ac1ee359690))
- Notifications: each running task is its own notification with its own bar; library list rebuild rate-limited; Home sections ease in; upload buttons ([`1953925`](https://github.com/maxcodl/PaperPlay/commit/19539251884d25456e6958c6247d579d259ef35c))
- Delete: extra bots are judged by Telegram's own answer per post, not by a failed fetch; notification also shows deleting and updates faster ([`4e7e97e`](https://github.com/maxcodl/PaperPlay/commit/4e7e97eb57743467ec250f8e6b033b8037d88f35))
- Selection bar: play, playlist and favorite as icons so the count fits ([`11e5fb6`](https://github.com/maxcodl/PaperPlay/commit/11e5fb6d643d25f41b0298d21b0e8a7b8fd5a085))
- Uploads: speed, totals and time left, percent per file, and an Upload entry on Profile ([`fb8138f`](https://github.com/maxcodl/PaperPlay/commit/fb8138f747d209f9ac2022e2d6c472c0ce72e553))
- Selection bar can delete songs from Telegram; duplicates buttons wrap instead of squashing ([`01b1e84`](https://github.com/maxcodl/PaperPlay/commit/01b1e84bf431b493e26229732cbc131e770c8493))
- Delete: five posts per call so progress moves in small steps ([`da8b02d`](https://github.com/maxcodl/PaperPlay/commit/da8b02dfbbdcce4ca3430af3fe5f1ece1356da93))
- Duplicates: wider re-upload size match and a tick all but the best button ([`753c98b`](https://github.com/maxcodl/PaperPlay/commit/753c98b83a9a0bed79c4bb6eb79dbf79bfa66c96))
- Delete: extra bots take the posts the account and main bot could not, and the error names Telegram's reason ([`988ea34`](https://github.com/maxcodl/PaperPlay/commit/988ea34fd3101e3b2b3bb9e43674cf48e497c16c))
- Filter chip for songs the bot can't reach is always shown, with a count ([`145ba15`](https://github.com/maxcodl/PaperPlay/commit/145ba154b22f4aa8f43701b3600f50e27b316fd4))
- Start-up: Home waits for its lead covers, any-size cover shown while the exact one decodes, softer cover fade ([`42209a5`](https://github.com/maxcodl/PaperPlay/commit/42209a5ad17bfa9f6af53c27e34c2cbd95f28ab8))
- Songs only an account can read are greyed with a warning and can be filtered ([`e533c1c`](https://github.com/maxcodl/PaperPlay/commit/e533c1cd0798ec11ba97301c72206cb0ca1ce128))
- Update: find Shizuku builds with a suffixed package id ([`f59c692`](https://github.com/maxcodl/PaperPlay/commit/f59c69231b0f77df68e091512021e6da979c0833))

**Full changes:** [v1.9.4...v1.9.5](https://github.com/maxcodl/PaperPlay/compare/v1.9.4...v1.9.5)

## [1.9.4] - 2026-11-17

### Documentation
- Checklist for account songs, bit-perfect, details popup, standby, delete notice ([`675becf`](https://github.com/maxcodl/PaperPlay/commit/675becf28ae62130b87cd3811945f7dda5102667))

### Other changes
- Ui: equalizer shows a fader board, true audio a waveform ([`a0b9f8e`](https://github.com/maxcodl/PaperPlay/commit/a0b9f8e59e55c86770617e8372bdf83c5e9eea59))

**Full changes:** [v1.9.3...v1.9.4](https://github.com/maxcodl/PaperPlay/compare/v1.9.3...v1.9.4)

## [1.9.3] - 2026-11-17

### Other changes
- Scan: an extra bot takes over the songs saved as account songs when it can read their posts ([`24df215`](https://github.com/maxcodl/PaperPlay/commit/24df215840c8aa1a8aec9485d6cd33a9aa03ad1b))

**Full changes:** [v1.9.2...v1.9.3](https://github.com/maxcodl/PaperPlay/compare/v1.9.2...v1.9.3)

## [1.9.2] - 2026-11-17

### Other changes
- Streaming: remember which bot found an account song so later plays and covers go straight to it ([`225adcb`](https://github.com/maxcodl/PaperPlay/commit/225adcb727884b71af5811fcbe5a1fefc1b937a1))
- Player: stream errors answer the player and are logged, mpv skips its youtube-dl hook ([`a5ed339`](https://github.com/maxcodl/PaperPlay/commit/a5ed3390c6110ddae2012791d3bd14d2bf2191f6))
- Streaming: songs added through an account play through the bots when the account is gone ([`edd3bc5`](https://github.com/maxcodl/PaperPlay/commit/edd3bc541a323580856c1f1015237db51ef06fef))
- Standby: always release keep-screen-on, even if closing the dialog window fails ([`201be1b`](https://github.com/maxcodl/PaperPlay/commit/201be1b37c03dbf7743e426c5a77e8746715445a))

**Full changes:** [v1.9.1...v1.9.2](https://github.com/maxcodl/PaperPlay/compare/v1.9.1...v1.9.2)

## [1.9.1] - 2026-11-17

### Other changes
- Ui: Top bars look and the Dot and Text selection looks are wired; checklist ([`c9ac84f`](https://github.com/maxcodl/PaperPlay/commit/c9ac84f5692b54e17235b82d43807802bf1cb56a))
- Ui: player bar background is transparent, card or glass ([`50957af`](https://github.com/maxcodl/PaperPlay/commit/50957afe9a9914f0cc0a3cba85b6c1eb2d0d82fc))
- Ui: glass settings (edge, shadow, glow, saturation) apply to every glass surface ([`f0982e9`](https://github.com/maxcodl/PaperPlay/commit/f0982e928f63d0bed00ad262d400bd874404bb9d))
- Delete: say when copies stay in other chats and log which posts went ([`85dbc45`](https://github.com/maxcodl/PaperPlay/commit/85dbc45d3d44f4b722ed2b5c8e5273f2514cb115))
- Ui: keyboard shortcuts stay off while a text box holds focus ([`b923a48`](https://github.com/maxcodl/PaperPlay/commit/b923a483d05c829b1b4efa9adb859281cd2bb2ff))
- Ui: separate corner size for panels, cards, covers, chips and dialogs; the bit-perfect row matches the equalizer row ([`0c88c8c`](https://github.com/maxcodl/PaperPlay/commit/0c88c8ce4f0ff2d50977808f1d1bd66606f06902))
- Ui: Settings switch for the taskbar buttons ([`fab179e`](https://github.com/maxcodl/PaperPlay/commit/fab179e463d8bde5d001a0be1cb6563939456f19))
- Desktop: previous, play or pause and next buttons under the taskbar preview ([`b1111c1`](https://github.com/maxcodl/PaperPlay/commit/b1111c119511f57a026a5210029fe2b14827efed))
- Ui: the bar shows the sound status while Now playing is open ([`2408336`](https://github.com/maxcodl/PaperPlay/commit/240833647e16d6b442a3bc953b3ba14f18324db4))
- Player: mpv output reloads itself after under-runs and when the song's format changes, and logs what it opened ([`ee38aa6`](https://github.com/maxcodl/PaperPlay/commit/ee38aa600254a5454ecebde4d1c44e1e737cbe06))
- Ui: toggles use a contrast-aware on colour, equalizer bars icon, animated true-audio gem button ([`13fe78b`](https://github.com/maxcodl/PaperPlay/commit/13fe78bc2e95aae8b0e13a2e38d589b1a4e85fd9))

**Full changes:** [v1.9.0...v1.9.1](https://github.com/maxcodl/PaperPlay/compare/v1.9.0...v1.9.1)

## [1.8.11] - 2026-11-17

### Other changes
- Player: bit-perfect opens the device at each song's own rate and takes exclusive output again on every new song ([`1b63230`](https://github.com/maxcodl/PaperPlay/commit/1b63230c59ec35b28b1c4a97d613f7d6fc1541d3))
- Ui: toggle buttons show a fill when on ([`f2df8cb`](https://github.com/maxcodl/PaperPlay/commit/f2df8cb0644be4459c1e9c5a282913d9642b850e))
- Ui: smaller logo and version text in the Profile About row ([`2dddafb`](https://github.com/maxcodl/PaperPlay/commit/2dddafb14d3433bcdd16652b8a8607c5c93edb77))

**Full changes:** [v1.8.10...v1.8.11](https://github.com/maxcodl/PaperPlay/compare/v1.8.10...v1.8.11)

## [1.8.10] - 2026-11-17

### Documentation
- Sidebar lists fold like Tools ([`b93a7c5`](https://github.com/maxcodl/PaperPlay/commit/b93a7c530e3317cbc635805415c75b3bf5858880))

### Other changes
- Ui: Playlists and From Telegram fold like Tools in the PC sidebar ([`4d6d515`](https://github.com/maxcodl/PaperPlay/commit/4d6d515571d37ec281dd23b754ae5943096d4318))
- Player: mpv warnings go to the activity log ([`e882046`](https://github.com/maxcodl/PaperPlay/commit/e8820468fb016e81558ad16444827e013a475d65))

**Full changes:** [v1.8.9...v1.8.10](https://github.com/maxcodl/PaperPlay/compare/v1.8.9...v1.8.10)

## [1.8.9] - 2026-11-17

### Other changes
- Ui: the PC bar leaves out transport while Now playing is open, bit-perfect gets its own icon ([`9714674`](https://github.com/maxcodl/PaperPlay/commit/97146740f261690f83fe66e31927724d258f359f))
- Sync: a playlist change reaches linked devices within seconds ([`3ff3d8b`](https://github.com/maxcodl/PaperPlay/commit/3ff3d8b3ff0294b5468df21699ec23456712d1a9))
- Installer: end the app without its child processes so the in-app updater's setup survives ([`066a423`](https://github.com/maxcodl/PaperPlay/commit/066a42325f81ed45d63d2f00a36aedf1e127ede5))
- Ui: smaller playlist cards on Home so more show in the sideways row ([`6635ff0`](https://github.com/maxcodl/PaperPlay/commit/6635ff0f50ddfe7398d73c5aee2ca24a07a2d639))

**Full changes:** [v1.8.8...v1.8.9](https://github.com/maxcodl/PaperPlay/compare/v1.8.8...v1.8.9)

## [1.8.8] - 2026-11-17

### Other changes
- Ui: one details popup for the song and its sound ([`a1ac296`](https://github.com/maxcodl/PaperPlay/commit/a1ac296dca237823d92305fc05111edf6e7fadfd))
- Ui: bit-perfect button in the PC player bar ([`d61d03a`](https://github.com/maxcodl/PaperPlay/commit/d61d03a113b75e1f0f97cc549fa25a5dfa77a991))
- Player: mpv engine gives back exclusive output while paused and takes it again on play ([`2fcfdd7`](https://github.com/maxcodl/PaperPlay/commit/2fcfdd77ebf494f48dad8e95dfea683b59636f1b))
- Memory: trim idle pages when the PC window is hidden, free decoded covers when the phone app is in the background ([`c051b1f`](https://github.com/maxcodl/PaperPlay/commit/c051b1f2ba025ed29935cbd1dd1abed9c3ef1618))
- Ui, core: a picked cover is shrunk once when saved ([`e396023`](https://github.com/maxcodl/PaperPlay/commit/e3960236ad55520ebc4914aff78c5cd8568f9399))
- Ui: the page under the full player is not composed while the player covers it ([`31e93be`](https://github.com/maxcodl/PaperPlay/commit/31e93be57991e04efd74e1bef6abef07d3f137c8))
- Ui: Home keeps recently played on top and folds the other shelves into one row of cards ([`e51aba4`](https://github.com/maxcodl/PaperPlay/commit/e51aba44e4a5b6d9d7884e30f6c3fcbd384ef82f))
- Installer: end the tray-hidden app before replacing files ([`9a8560f`](https://github.com/maxcodl/PaperPlay/commit/9a8560fdf236e36642e03ae684e1b85c59311077))

**Full changes:** [v1.8.7...v1.8.8](https://github.com/maxcodl/PaperPlay/compare/v1.8.7...v1.8.8)

## [1.8.7] - 2026-11-17

### Other changes
- Ui, player: bit-perfect mode on the PC, bass gives back some level, Output info from the player bar ([`f1486e6`](https://github.com/maxcodl/PaperPlay/commit/f1486e6a37eaad3f2c4b2368ddd7465360758f8d))

**Full changes:** [v1.8.6...v1.8.7](https://github.com/maxcodl/PaperPlay/compare/v1.8.6...v1.8.7)

## [1.8.6] - 2026-11-17

### Other changes
- Ui: Bass dial on the PC with the mpv engine and an Equalizer button in the player bar ([`c909213`](https://github.com/maxcodl/PaperPlay/commit/c909213f3c7c6bafa6c418eeb155f090d79c4d6e))
- Ui: playing song and queue pick up a changed cover at once ([`ac2aa15`](https://github.com/maxcodl/PaperPlay/commit/ac2aa15e4a72a10a3a11dbd29d652362ed356e47))
- Player: mpv engine remembers a seek made before the song loads ([`6b1fef4`](https://github.com/maxcodl/PaperPlay/commit/6b1fef4290ee0d14fca275a039f3bf6f6a351235))

**Full changes:** [v1.8.5...v1.8.6](https://github.com/maxcodl/PaperPlay/compare/v1.8.5...v1.8.6)

## [1.8.5] - 2026-11-17

### Documentation
- Mpv engine notes and checklist ([`20a15d1`](https://github.com/maxcodl/PaperPlay/commit/20a15d1f4dc7393e08227471f042fe331fd48b65))

### Other changes
- Player: mpv output info reads the real exclusive setting and names the default device ([`0d62b75`](https://github.com/maxcodl/PaperPlay/commit/0d62b758316b1c82014131ccc68f758e94d5ec85))
- Ui: PC settings for the mpv engine, exclusive output and correction profile ([`d915b89`](https://github.com/maxcodl/PaperPlay/commit/d915b89a27c6e2d0f449a12d7f48a1f2ed9b897c))
- Player: mpv engine for the desktop with equalizer, bass, profiles and exclusive output ([`473e388`](https://github.com/maxcodl/PaperPlay/commit/473e3880d9df2c6186dc2087cd285c1882157b1c))

**Full changes:** [v1.8.4...v1.8.5](https://github.com/maxcodl/PaperPlay/compare/v1.8.4...v1.8.5)

## [1.8.4] - 2026-11-16

### Documentation
- Audio engine rules and checklist ([`4a15dd4`](https://github.com/maxcodl/PaperPlay/commit/4a15dd4bea7ac3477afa122868d729df71e597e9))

### Other changes
- Ui: equalizer in the player menu, bass slider, earphone presets, engine rows in output info ([`5356454`](https://github.com/maxcodl/PaperPlay/commit/53564548c2f2e469e6d7dd9bdc2b59cf74c91bc4))
- Player: run the engine equalizer and bass in the Android audio path ([`d63107e`](https://github.com/maxcodl/PaperPlay/commit/d63107e79a3eec3ef10f74fcc0a98b48cb46b0a7))
- Engine: Rust equalizer, bass and limiter library ([`faee885`](https://github.com/maxcodl/PaperPlay/commit/faee8850b5229e724f3f5f581d5f9e6ce01f5b91))

**Full changes:** [v1.8.3...v1.8.4](https://github.com/maxcodl/PaperPlay/compare/v1.8.3...v1.8.4)

## [1.8.3] - 2026-11-16

### Fixed
- Remove the stray space from the repository URLs after the rename ([`c91d9cf`](https://github.com/maxcodl/PaperPlay/commit/c91d9cf52f105fa696427d113d23eb34f7a0434c))

**Full changes:** [v1.8.2...v1.8.3](https://github.com/maxcodl/PaperPlay/compare/v1.8.2...v1.8.3)

## [1.8.2] - 2026-11-16

### Other changes
- Playback: picking from the queue keeps its order (shuffle no longer reshuffles it) and rewind goes back to the song played before ([`0912b8c`](https://github.com/maxcodl/PaperPlay/commit/0912b8cce0976c0ccfbe973a56a4eb88e2745bed))

**Full changes:** [v1.8.1...v1.8.2](https://github.com/maxcodl/PaperPlay/compare/v1.8.1...v1.8.2)

## [1.8.1] - 2026-11-16

### Other changes
- Desktop player: shorter input buffer so a song starts sooner, and the log says codec, rate and start delay ([`89b7692`](https://github.com/maxcodl/PaperPlay/commit/89b7692780baad9470fcfe994f486883a30a44a3))
- Playback: a short fade on pause and on resume, none when a song starts fresh ([`b2a5b28`](https://github.com/maxcodl/PaperPlay/commit/b2a5b28cd17bae5ce522a7ed09015de6a4449624))
- Desktop: picking a music folder logs what it found, reports a read error, and answers on the window's own thread ([`9bd9756`](https://github.com/maxcodl/PaperPlay/commit/9bd975635f79badf42696bd94add90dc77d4a0eb))
- Missing songs: the add button says why it cannot add instead of doing nothing ([`ddb0566`](https://github.com/maxcodl/PaperPlay/commit/ddb0566a1774dea0fc21f01ddc9469caba0929a4))
- Log: a removed song names the code that removed it ([`4a69017`](https://github.com/maxcodl/PaperPlay/commit/4a6901777495ee916cdd94c68e3bc85b45b944a3))
- Devices: a screen with nothing playing follows the paired device that plays ([`1925fcc`](https://github.com/maxcodl/PaperPlay/commit/1925fcc9c6594a9f485ca809660f01fedc78e337))
- Playback: the song and the next two download in full, so seeking in them is instant ([`8db8e2b`](https://github.com/maxcodl/PaperPlay/commit/8db8e2b3deb432190044af0225060c4a048ac586))
- Desktop player: a stream end right after a seek is not the end of the song, the song reopens at the place asked for ([`e7190be`](https://github.com/maxcodl/PaperPlay/commit/e7190be5314df6e800f341b177038c7159568646))
- Desktop: Open in Telegram uses the t.me link, a browser cannot open tg:// ([`b2a8578`](https://github.com/maxcodl/PaperPlay/commit/b2a85787ae98a8687e1f7a51aa11bb8e1e8998de))
- Desktop: the Duplicates page is a lazy list and gets no scrolling column, which crashed with an infinite height ([`57cc3cc`](https://github.com/maxcodl/PaperPlay/commit/57cc3ccde79270cd1efe82a30eb56794f01d2441))

**Full changes:** [v1.8.0...v1.8.1](https://github.com/maxcodl/PaperPlay/compare/v1.8.0...v1.8.1)

## [1.8.0] - 2026-11-16

### Added
- Auto filing switch, file now button and after-scan trigger ([`b249e15`](https://github.com/maxcodl/PaperPlay/commit/b249e156aaba7639a8ef6a8dd5226d19e641b317))
- Auto filer copies or downloads and uploads songs into main chat topics ([`05f26c7`](https://github.com/maxcodl/PaperPlay/commit/05f26c73471a1a679fa44e1bb40a58539f3c3633))
- Device addresses in a dropdown ([`ed33c67`](https://github.com/maxcodl/PaperPlay/commit/ed33c67787a2018ca8cc2bd469b1710877e8efd0))
- Log app lifecycle, system, network, screen and setting events ([`a4f810b`](https://github.com/maxcodl/PaperPlay/commit/a4f810ba0f8a37e882246c9425bd6073b83217de))
- Setting for how many messages each reading request asks about ([`3f0f141`](https://github.com/maxcodl/PaperPlay/commit/3f0f141482f4218195423afe6634e51d22e352db))
- Read the cover inside the start of the audio file when the post has no thumbnail ([`b0817e2`](https://github.com/maxcodl/PaperPlay/commit/b0817e25334bf674b3850f336ac685e7aeaf6867))
- Song info also asks LRCLIB, takes the closest title for songs with no artist, and logs each lookup ([`fcad995`](https://github.com/maxcodl/PaperPlay/commit/fcad99504ad5e3b5b285dfdb2731f24b2747999b))
- Scan removes songs whose post your account no longer sees and reports skipped posts and small songs ([`ac0e853`](https://github.com/maxcodl/PaperPlay/commit/ac0e85353d4f857478bc535c50cf2fb5bd6ee4fb))
- Search lists a matching artist first, above the songs ([`cf0e4d9`](https://github.com/maxcodl/PaperPlay/commit/cf0e4d913a516683ee3c248b0632357902952d05))
- Tapping a song on Song info left plays it ([`e156ed6`](https://github.com/maxcodl/PaperPlay/commit/e156ed679e84705e76fa6f27f320bc19a9a02f9c))
- Search ignores accents, forgives typos, matches inside words and ranks best match first ([`80a2934`](https://github.com/maxcodl/PaperPlay/commit/80a29342d7e23696b71d11908dc84f54bcf44224))
- Scan page steps also go to the activity log ([`e123e7c`](https://github.com/maxcodl/PaperPlay/commit/e123e7cfda7933cc918f4b3c9efc327357edea51))
- One Scan library page with a switch for each bot and the account; replaces repair and full rescan ([`7ebf215`](https://github.com/maxcodl/PaperPlay/commit/7ebf215691c8255708adc04a8c4c37bb0978bfba))
- Standby lyrics animation style, restore single lyric line widget ([`8cb8b2b`](https://github.com/maxcodl/PaperPlay/commit/8cb8b2bb4f5eec3e99e0df23dc32b4bd8693ebff))
- Standby alert icons, scrolling lyrics, two-tap exit, cover and accent colours ([`7d8f161`](https://github.com/maxcodl/PaperPlay/commit/7d8f16173e0fe8f72cd90f5ffd7b2f85fc20001d))
- Charging and notification icon support for standby, window bar hiding ([`a9514d8`](https://github.com/maxcodl/PaperPlay/commit/a9514d80d7c8f2fad9733cdebf8a5e0a6a8ffacf))
- Standby visualizer follows the audio, seven new styles including ASCII ones ([`2261d21`](https://github.com/maxcodl/PaperPlay/commit/2261d21d58c520b9730e8500ca615321d99ce276))
- Live audio spectrum from the player for visuals ([`95cb586`](https://github.com/maxcodl/PaperPlay/commit/95cb58697f0d4fe6320fc891e804f866d8f08053))

### Fixed
- Update repository references from PaperPlay-compose to PaperPlay in various files ([`2936ebc`](https://github.com/maxcodl/PaperPlay/commit/2936ebcfbb0c346e9d8f667b8616276109a2533d))
- Inline song rows key by copy ([`d7ce71d`](https://github.com/maxcodl/PaperPlay/commit/d7ce71d36f320f6bd048ba2271a53ba6d4756de6))
- Top artists come from all results ([`fc0bffd`](https://github.com/maxcodl/PaperPlay/commit/fc0bffd90efbedde47798231e894673bfb40b0ac))
- Log share is file only and creates its folder ([`f6d043f`](https://github.com/maxcodl/PaperPlay/commit/f6d043f1432cbda623c3e551f3dae72830240f95))
- Play log sink drains held lines before going live ([`bcac654`](https://github.com/maxcodl/PaperPlay/commit/bcac65463b4e5e57cafde4d32767cd71da6d605c))
- Search ranks relevance first, wider typo prefixes, folds combining accents ([`7ee3632`](https://github.com/maxcodl/PaperPlay/commit/7ee3632efb331644b822e9ed092d2b6026622f5a))
- Auto filer retries after an hour, checks main chat, confirms delete ([`23fba31`](https://github.com/maxcodl/PaperPlay/commit/23fba31aa8aab75154c57414b94dfefb16a3c93a))
- Only the owner's account confirms a post is gone; account failure falls back to the bot ([`ce7524b`](https://github.com/maxcodl/PaperPlay/commit/ce7524b4cb8b58071f9ed790a447de561dce3a51))
- Empty read of a cached file refreshes its path ([`041c83b`](https://github.com/maxcodl/PaperPlay/commit/041c83b760975277ee6171c968e47cd2bf9ebda4))
- Rescan moves on to the next reader when a lookup is refused ([`814a6b5`](https://github.com/maxcodl/PaperPlay/commit/814a6b5b8f0d0bc8e289c2a17d005d70543cf927))
- Skip from pause counts as playing for the download window ([`3405e16`](https://github.com/maxcodl/PaperPlay/commit/3405e16680339fb8fda809bba46762c737cd498e))
- Log export and rotation share a lock, copy a fixed snapshot ([`8c02f69`](https://github.com/maxcodl/PaperPlay/commit/8c02f69f5cb87c805b9b5d6b3f3d056f7378441e))
- Covers retry unanswered songs, keep chosen covers, skip streaming files ([`5a7cdb6`](https://github.com/maxcodl/PaperPlay/commit/5a7cdb6304b08e490388331e2cc513e84f2baf28))
- Account reads fail on stalled paging and deletes stay unresolved when unchecked ([`7ae73ba`](https://github.com/maxcodl/PaperPlay/commit/7ae73ba4e20f2009895f031221d2044539aeba8f))
- Account read keeps no stale snapshot and prunes only what it covered ([`c86a083`](https://github.com/maxcodl/PaperPlay/commit/c86a08365356f8d189c4a7d36275acf3f2a239a2))
- Network log line formats the supplied capabilities ([`753b107`](https://github.com/maxcodl/PaperPlay/commit/753b10733691b790d512bef07b2c8fe03f4ee046))
- Auto filer passes the duration as an Int ([`54e5033`](https://github.com/maxcodl/PaperPlay/commit/54e503388a1429db16f011f8deeba5225954e4c9))
- Cover search skips the background rate-limit queue and times out after 8 s ([`88e72d2`](https://github.com/maxcodl/PaperPlay/commit/88e72d267515a4eedac45b6cfc0b5021c47286b6))
- Enter in the cover and tag search boxes runs the search ([`6cd28f0`](https://github.com/maxcodl/PaperPlay/commit/6cd28f07b254723304e858ea31a971805d30eeb1))
- Share and save the log as a streamed file, not one big string ([`6475c00`](https://github.com/maxcodl/PaperPlay/commit/6475c00f4ad2254ca7e9164ea62d7484c55b7c52))
- Restoring the saved index on the account page runs off the main thread ([`0cca480`](https://github.com/maxcodl/PaperPlay/commit/0cca4809fc35640bf9925f6d737ca538aca1de2b))
- Library reads stay stable while posts are deleted; Delete button follows the mini player ([`f1ced93`](https://github.com/maxcodl/PaperPlay/commit/f1ced93703d006f8d90910c517952b50e66f30f6))
- Account reads the chat only after loading it, so a new session no longer says chat not found ([`fb5b18a`](https://github.com/maxcodl/PaperPlay/commit/fb5b18a9a58ee8210ad6091cb5d1307d4cbe1a99))
- Account delete checks what is really gone and logs Telegram's reason ([`6f9cbfd`](https://github.com/maxcodl/PaperPlay/commit/6f9cbfd60b9adf6b905ba095cf8d8d13a8c1e56b))
- Song info tries title and artist swapped when nothing matched ([`9e174fc`](https://github.com/maxcodl/PaperPlay/commit/9e174fc92e62badaef7bbcbd20279512ca7516a1))
- Covers give up for good only when Telegram answered, log why a cover is missing, account knows every library chat ([`0006641`](https://github.com/maxcodl/PaperPlay/commit/00066414dc510c3937e4bd170c80ab92b3ac1005))
- Song info and covers are not asked again by themselves; a scan from the scan page asks for everything again ([`7a3e7c9`](https://github.com/maxcodl/PaperPlay/commit/7a3e7c9e8cfd19ac42c4eb4305121d062ec6284c))
- No automatic full rescan at start; only posts newer than the last read ([`d2ff80b`](https://github.com/maxcodl/PaperPlay/commit/d2ff80b564e1b4f314a04d76984bf451eb0ee50c))
- Covers also read Telegram thumbnails through your account, and songs given up on are tried again once ([`d7cfb32`](https://github.com/maxcodl/PaperPlay/commit/d7cfb329dfa74d2d198d377f9fdbc27b30c5a0af))
- Repeat posts kept as copies are not counted as missing; scan log shows how many ([`5abcbbd`](https://github.com/maxcodl/PaperPlay/commit/5abcbbd75031c951179e120d15fac953d276f8c9))
- Posts missing from the library are found by message id, not by matching title and artist ([`56f2428`](https://github.com/maxcodl/PaperPlay/commit/56f24286544c659c359ecb37cf78508cca552400))
- Account scan adds every main chat post the library has no row for, and logs how many it saw ([`d1c35eb`](https://github.com/maxcodl/PaperPlay/commit/d1c35ebc7b01f79dcf0cd1ad9b0394844757b63e))
- Full rescan shows and paces the check of saved songs, in batches of 100 ([`f81b29e`](https://github.com/maxcodl/PaperPlay/commit/f81b29eeee1f00e7c062e133d12307b28e0be172))
- Start the volume watcher after playbackMeta exists, it crashed on start ([`484e5d5`](https://github.com/maxcodl/PaperPlay/commit/484e5d55cd10c4680def7237d5ff63118b7f9ba5))
- Next and previous start playing when paused ([`b566ae0`](https://github.com/maxcodl/PaperPlay/commit/b566ae010ded344402ce71978c3db59c2393da40))
- Full rescan also reads with extra bots and the account; account on by default in repair ([`fb15345`](https://github.com/maxcodl/PaperPlay/commit/fb1534544c9ae35684a4df294373daedc573935f))
- Status toast stays dismissed during a scan and slides out fully ([`541125f`](https://github.com/maxcodl/PaperPlay/commit/541125f4e199588841e072faf98a5fe58698ed3f))

### Improved
- Bound memory caches, fix lifecycle leaks, and defer engine startup ([`fd71732`](https://github.com/maxcodl/PaperPlay/commit/fd7173253bbf9de3ce4024921619480c7b87e97b))

### Documentation
- Checklist for the event log, log sharing and standby lyrics ([`c2d43d2`](https://github.com/maxcodl/PaperPlay/commit/c2d43d262d9df4c72a04eb8b3f15be4e308bb8f0))
- AGENTS.md with rules for contributors and agents ([`e1f3b64`](https://github.com/maxcodl/PaperPlay/commit/e1f3b648d97d02efad5a35d70f066c53105499a8))
- Checklist for the scan page, account reading, duplicates and rate limits ([`bc847a4`](https://github.com/maxcodl/PaperPlay/commit/bc847a43e062b112e26e940851c25d974e61210c))
- Checklist for the logging, crash records and memory line ([`61068b4`](https://github.com/maxcodl/PaperPlay/commit/61068b4f9e03d29299ec1baa72c5c782cfa7e945))
- Checklist for the standby lyrics, colours and exit changes ([`4d9a536`](https://github.com/maxcodl/PaperPlay/commit/4d9a536a8caecebc2e61db444a2980d6bf6c8e0e))
- Checklist for the standby visualizer and alert icons ([`24df364`](https://github.com/maxcodl/PaperPlay/commit/24df364f85911a7a7f0028a9a3ebd33852ae05e1))

### Other changes
- Checklist: rewind, packaging, repository ([`30bc86d`](https://github.com/maxcodl/PaperPlay/commit/30bc86dac61dbccac68a608098879cd6b7a266f2))
- Agents: touch blocking, artists, covers, merge rules, rewind and process rules ([`c67617a`](https://github.com/maxcodl/PaperPlay/commit/c67617a017b1bba6a8f3afaaa1b1959d394d9ff5))
- Readme: rewind, lyrics choice, compilation covers ([`08e8a74`](https://github.com/maxcodl/PaperPlay/commit/08e8a747cafa32d032653360ca71c867fa9b62f7))
- Desktop package: include java.management so the memory line works ([`8db322d`](https://github.com/maxcodl/PaperPlay/commit/8db322d4b85f2a3a3ec88f6702a0df19a64a4d40))
- Rewind: one press plays the song again from the start, a second press within 2.5 s goes back, and the first song only restarts ([`ad943f2`](https://github.com/maxcodl/PaperPlay/commit/ad943f2daf8883f6cf7a03b7763d35e5e78fae1f))
- Covers: a compilation is never the cover or the first album match, and a button resets songs that got one ([`f0e2e46`](https://github.com/maxcodl/PaperPlay/commit/f0e2e46076aae35d20e8c7041c199bbea0702ed5))
- Player and bars take the touches that land on them, so nothing behind is pressed ([`f6258e1`](https://github.com/maxcodl/PaperPlay/commit/f6258e13b598cf60c75f0c945ae42bdca1e9a140))
- Checklist: audio, lyrics and covers ([`70deac6`](https://github.com/maxcodl/PaperPlay/commit/70deac603c4a8ca22f563f25842a41b9e28d843b))
- Lyrics: pick another version (original, romanized, translation, other records) for a song ([`640f729`](https://github.com/maxcodl/PaperPlay/commit/640f7297fbd7fbd57e2d89f8bfc83783002f7dc0))
- Sync: lyrics converge, a text chosen by hand wins, the choice and its time travel ([`5e818ca`](https://github.com/maxcodl/PaperPlay/commit/5e818caa59cf398b6efad64b9d72f402659f6ac6))
- Sync: devices pick the same album tags and cover when each found its own ([`99a29b6`](https://github.com/maxcodl/PaperPlay/commit/99a29b6e889e879e11bb9d2659c1c178129d9088))
- Audio: float output so 24-bit files are not cut to 16 bits without dither, and log the output format ([`e19c680`](https://github.com/maxcodl/PaperPlay/commit/e19c680b9d94112f2eea8f698f34b897b7a9356a))
- Checklist: status at the end of 16 Nov ([`7e8b24a`](https://github.com/maxcodl/PaperPlay/commit/7e8b24acbd9c971a6ce933b7c7974088aea8a6ae))
- Agents: git status before builds, release script, known failing test ([`32dbc26`](https://github.com/maxcodl/PaperPlay/commit/32dbc26579562edaa1b9115f7e5398d2c3d794fc))
- Readme: scan page, topic lists, shared player and sync, tappable artists, Spotify account list ([`672bcf2`](https://github.com/maxcodl/PaperPlay/commit/672bcf27dd97903f2aa6420a17885ad6ecb7f2bd))
- Player and song menu: tappable artists and album, go to artist or album ([`1864dbc`](https://github.com/maxcodl/PaperPlay/commit/1864dbcb91b7c9b2dfa4e855f1f300a5cf7ff466))
- Artists: a credit splits into artists, each opens its own page, and so does the album ([`a3a45fc`](https://github.com/maxcodl/PaperPlay/commit/a3a45fc247da3408381229a0a32f7426dd088f95))
- Checklist: PC parity ([`f131b6f`](https://github.com/maxcodl/PaperPlay/commit/f131b6f64aca9f80ba973a65bb50ad6b954815ae))
- Desktop: right click menu on songs, Alt+Left back, sharing to clipboard and Explorer, Spotify import in the sidebar, keep-on-device pin on every list ([`068c496`](https://github.com/maxcodl/PaperPlay/commit/068c4964b7227d9408ff3854b31e064772946934))
- Spotify: lists the account's own playlists for one-tap import ([`4319bec`](https://github.com/maxcodl/PaperPlay/commit/4319bec7fd0a91696e75f413d4fc921b74b081af))
- Sync: a Spotify playlist keeps its link and waiting list on every device ([`bd26de4`](https://github.com/maxcodl/PaperPlay/commit/bd26de4431029d84dffb9101f6420c482baecfd6))
- Sync: a brake on mass removal, removals are logged, a song posted again leaves the deletion record, and a clear button ([`d6873cc`](https://github.com/maxcodl/PaperPlay/commit/d6873cc271ba47fbccbd412f7aa9edf92375c278))
- Checklist: devices, sync and standby ([`8b3c5a2`](https://github.com/maxcodl/PaperPlay/commit/8b3c5a25206efe5e8e788787d1bcf33c7754c4c6))
- Standby: faded lyric list, plain lyrics, no-lyrics notice, grayscale cover ([`6a4e00c`](https://github.com/maxcodl/PaperPlay/commit/6a4e00cdc88e7891cc3d8302762dfb1ff9f08786))
- Devices: state with the sound output, stale states ignored, source switch waits for the other device ([`4d853a1`](https://github.com/maxcodl/PaperPlay/commit/4d853a132fab013a5cd285d23a754f049f71c2ae))
- Desktop: the real Windows sound output name and type ([`edea23f`](https://github.com/maxcodl/PaperPlay/commit/edea23f423b17fcd0c8c2f8936bd1d0340288abe))
- Sync: songs deleted on one device are removed on the other, the record travels on ([`cf5ff54`](https://github.com/maxcodl/PaperPlay/commit/cf5ff54e4ee23c379e8308c06149a58d4abca49c))
- Agents: ui rules ([`11ba1c6`](https://github.com/maxcodl/PaperPlay/commit/11ba1c6c9c66108cb06a39c995d5a53f8c193610))
- Checklist: sidebar tools row ([`5c39ee6`](https://github.com/maxcodl/PaperPlay/commit/5c39ee6e007e6c5f8e139522238575e6efaec1a7))
- Desktop sidebar: Tools is a row with an icon and fold arrow, Settings set apart by a divider ([`086f578`](https://github.com/maxcodl/PaperPlay/commit/086f5781b72ec2eb4a6f02e29bb79d9f7e7a798e))
- Player: says which device the music is playing on ([`2c3cc8c`](https://github.com/maxcodl/PaperPlay/commit/2c3cc8ca4e115dc83b21fb506cbbe0059ffe8853))
- Desktop db: wait up to 30 s for a locked database and use WAL, so concurrent writes do not close the app ([`87965cc`](https://github.com/maxcodl/PaperPlay/commit/87965cc840db9ec07cc280376316a5e3d9a0f24f))
- Sync: song info, lyrics and covers fill in between linked devices; hand-made data wins over automatic ([`3124d43`](https://github.com/maxcodl/PaperPlay/commit/3124d4331404b34a04079585a5f76de68905d16f))
- Player: shows and controls the other device's song, a one-tap source switch, and a strip when another device plays ([`7e5df3a`](https://github.com/maxcodl/PaperPlay/commit/7e5df3a2b0f15207caa0bf383c629ae7ee2f45b5))
- Devices: seek and play-this-song controls, position in the playing state, and a switchable active output ([`03cd7f8`](https://github.com/maxcodl/PaperPlay/commit/03cd7f889b6785a5d4e1c7ba36efbd8993bab75c))
- Scan page: the account counter says songs are added when the read ends ([`d8f597a`](https://github.com/maxcodl/PaperPlay/commit/d8f597a10e94d6cbe1b81c0d4a3ac806cf7303f8))
- Desktop sidebar: Tools is a drop-down with the everyday tools ([`b28dc0f`](https://github.com/maxcodl/PaperPlay/commit/b28dc0faab5e95175e1389bbdff4811cb8ef3f3f))
- Telegram topic lists on Home and in the desktop sidebar, apart from the playlists ([`d7fd42b`](https://github.com/maxcodl/PaperPlay/commit/d7fd42b5422730e1fec61eaabdb67ed7a29a711d))
- Settings: explanations sit behind an info button next to each title ([`d7dc92f`](https://github.com/maxcodl/PaperPlay/commit/d7dc92f35cb1ed02c716df0f7edaefe5aa08d705))
- Library: the Telegram topic lists under Playlists refresh with the library and include topics Telegram never named ([`114c6dc`](https://github.com/maxcodl/PaperPlay/commit/114c6dc562a2c44633a1e1d19ec03805e6993b7a))
- Delete: steps go to the Activity log and the playback log ([`d63185b`](https://github.com/maxcodl/PaperPlay/commit/d63185b53a47fb3620e3f00704169e68bfbbdd13))
- Duplicates: show a running delete's progress while the page loads, and do not check for gone posts during a delete ([`907e9b9`](https://github.com/maxcodl/PaperPlay/commit/907e9b9e22f559cb50cca9099607c1e255e7d792))
- Delete: your account deletes first, in calls of 100, so progress shows and old posts are not refused one by one ([`cd14eb9`](https://github.com/maxcodl/PaperPlay/commit/cd14eb932a95ffff255cba8e66e272540df66f81))
- Log which code removes a song from the library ([`3a485ab`](https://github.com/maxcodl/PaperPlay/commit/3a485ab92b5db94be4f709a4c5b1b5217f6fdcd2))
- Delete: a post to keep or a listed post counts as gone only when your account no longer sees it ([`69fea0f`](https://github.com/maxcodl/PaperPlay/commit/69fea0f6efa072d431b40c3a9351932e6876c10f))
- Duplicates: a lower quality copy is always suggested for deletion, in any topic ([`8c65165`](https://github.com/maxcodl/PaperPlay/commit/8c65165f877d577a4489a2b067ddbf4bcf37d4fa))
- Stream: when TDLib moves a finished download out of temp, ask it for the new path instead of stopping the song ([`f25e1a7`](https://github.com/maxcodl/PaperPlay/commit/f25e1a70fa27e341e69adb7e376160af0c334292))
- Delete: a post the bot reports as not found only counts as gone when your account no longer sees it ([`83215c0`](https://github.com/maxcodl/PaperPlay/commit/83215c043a31088c4fba933e2630a21d79f91a02))
- Account scan fetches the names of the main chat's topics, so repeats are not listed under 'Unnamed topic' ([`d009d44`](https://github.com/maxcodl/PaperPlay/commit/d009d449f6f6a2f9b8b345075985144148dffc71))
- Automatic reads are held to 50 requests a minute ([`951f328`](https://github.com/maxcodl/PaperPlay/commit/951f32854db567dc58494016ca1189dab7ebfe72))
- Only a scan the owner starts uses the messages-per-request setting; automatic reads use 100 ([`16cd7c8`](https://github.com/maxcodl/PaperPlay/commit/16cd7c8983ca308aea2e209969bb4f7cb5a59f28))
- Reading: after two waits in a row with a big request the size goes back to 100 and the read stops ([`45bae3a`](https://github.com/maxcodl/PaperPlay/commit/45bae3a54ab5fd6ba68bf5e5e1d48b9def64fe53))
- Duplicates: never mark every post of a group, even when another group also ticks one of them ([`04f679b`](https://github.com/maxcodl/PaperPlay/commit/04f679be0a871778d47f0be4b1c709d0ccfd3d50))
- Scan page counts posts while the account reads, since repeats are included ([`c66c990`](https://github.com/maxcodl/PaperPlay/commit/c66c990fb47bd18c80e915a6a223fa4ddd5e8d27))
- Account read shows the real count while reading, not an estimate that ran ahead and dropped back ([`f474e59`](https://github.com/maxcodl/PaperPlay/commit/f474e5901529a2e99a06617b89e80ec1648f37fd))
- Account read keeps going past an empty page and logs Telegram's own post count ([`30e75b4`](https://github.com/maxcodl/PaperPlay/commit/30e75b4d6deb1106fbead8cdacf1058fbb40d367))
- Up to 500 ids per reading request, put back to 100 if Telegram refuses; scan notes come from the full read ([`8e8f668`](https://github.com/maxcodl/PaperPlay/commit/8e8f668ae6c5ffc7bc5dadd6f9bc110f8238ac84))
- Log how many posts each account search returned ([`4736ee5`](https://github.com/maxcodl/PaperPlay/commit/4736ee5881e63208ad2b3c706513f6f700000d7d))
- Ui: Home placeholders cross-fade into the page instead of going blank first ([`018019e`](https://github.com/maxcodl/PaperPlay/commit/018019e48f28b46b2403cb9f199cd74820b1b8b8))
- Ui: Telegram page shows account state and no speed dials, account copy speed moves to the account page, logout tells what happened, up to 200 messages per request ([`fe9db5d`](https://github.com/maxcodl/PaperPlay/commit/fe9db5dc43f67cbbadd0266aef29d603d1e46698))
- Ui: Songs list also shows every repeat post of a file as its own row ([`6191e14`](https://github.com/maxcodl/PaperPlay/commit/6191e14a0e16c40ce98e0f58060369975cbf1fa4))
- Ui: Delete button on Duplicates sits just above the bottom bar ([`e236fb6`](https://github.com/maxcodl/PaperPlay/commit/e236fb6eeb3eebe1c5a9204a57d6b46063bab90e))
- Ui: song rows always show format, bitrate and size, format first and size on the right ([`10cbcb0`](https://github.com/maxcodl/PaperPlay/commit/10cbcb028db40eff5214c5d2ebd578607652a7f5))
- Ui: Home shows all placeholders first and fades in once ready; placeholders shimmer, covers too ([`916b9ff`](https://github.com/maxcodl/PaperPlay/commit/916b9ffdc9a8929c17eb6fe26be6494738968cb0))
- Ui: merge Devices and Storage on Profile ([`046041b`](https://github.com/maxcodl/PaperPlay/commit/046041b0b1678fa61ab8c60b3451033c301458e7))
- Ui: shorter Library list on Profile ([`fe931da`](https://github.com/maxcodl/PaperPlay/commit/fe931da504f62587aab825c829f42a2b9bf4e19f))

**Full changes:** [v1.7.0...v1.8.0](https://github.com/maxcodl/PaperPlay/compare/v1.7.0...v1.8.0)

## [1.7.0] - 2026-11-14

### Added

- Record crashes, how the last run ended, and the system log ([`c2cf455`](https://github.com/maxcodl/PaperPlay/commit/c2cf455c5855404b6ce20add2b6e6f78d0aaff95))
- Share the full log as a file or text from the Log page ([`01bf96a`](https://github.com/maxcodl/PaperPlay/commit/01bf96abcc58baa1882e36a85cd5c27e3d8e0d45))
- Memory line every ten seconds in the log ([`fdea970`](https://github.com/maxcodl/PaperPlay/commit/fdea970f493a33a9f5e41442c3042ea0a95a4ae0))
- Playback log kept on disk with every player, stream and file event ([`5e97c42`](https://github.com/maxcodl/PaperPlay/commit/5e97c42508f42dc926854f9b00aab73f4b79cbf6))

**Full changes:** [v1.6.0...v1.7.0](https://github.com/maxcodl/PaperPlay/compare/v1.6.0...v1.7.0)

## [1.6.0] - 2026-11-14

### Added

- Scan banner shows the bot's name ([`de64d8a`](https://github.com/maxcodl/PaperPlay/commit/de64d8a243fe4c4dbce0d530915ee7cf5f83be35))
- Indexing count goes up smoothly ([`95d1434`](https://github.com/maxcodl/PaperPlay/commit/95d143414fdafa2781c8109a9c47c6ed3513a5c1))

### Documentation

- Checklist for indexing count and bot names ([`3877980`](https://github.com/maxcodl/PaperPlay/commit/38779808794ff936470ad5204c4a7e195945e209))

**Full changes:** [v1.5.0...v1.6.0](https://github.com/maxcodl/PaperPlay/compare/v1.5.0...v1.6.0)

## [1.5.0] - 2026-11-14

### Added

- Smooth sync counter, full scan shows which bot or account is reading ([`427f18b`](https://github.com/maxcodl/PaperPlay/commit/427f18b24bbfc69fcb5cac50b6990aa4c73b3193))
- Duplicates delete counts one by one, page updates live and scrolls to top ([`3c5c03f`](https://github.com/maxcodl/PaperPlay/commit/3c5c03fb9a02f3495151fe2b231f346834321997))

### Documentation

- Checklist for the last round ([`26768dd`](https://github.com/maxcodl/PaperPlay/commit/26768ddf43350b869109d465b3e78890fd5e3eee))

**Full changes:** [v1.4.0...v1.5.0](https://github.com/maxcodl/PaperPlay/compare/v1.4.0...v1.5.0)

## [1.4.0] - 2026-11-14

### Added

- Library settings in drop-downs, read with other bots after a rescan ([`80ca842`](https://github.com/maxcodl/PaperPlay/commit/80ca842f2d7e78b59a7aa5d80126a33d7ccf4148))
- Song info left page redesign, tasks open the live list ([`d49ccc7`](https://github.com/maxcodl/PaperPlay/commit/d49ccc7866b848fd1362a8350273c1dd14b99160))
- Faster song info, Deezer first ([`e8ce2df`](https://github.com/maxcodl/PaperPlay/commit/e8ce2df67af12f3959815d036852880943d98276))
- Reading speed adjusts itself ([`977f251`](https://github.com/maxcodl/PaperPlay/commit/977f251e00e52f5084649b9c389ac93a9da115e5))
- Search songs by language ([`2bbe168`](https://github.com/maxcodl/PaperPlay/commit/2bbe168e93d30b830aab7da785a3e932cba65b1e))
- Duplicates page with a floating delete, auto-ticked extras, topic names and a lazy list ([`fbb4fdb`](https://github.com/maxcodl/PaperPlay/commit/fbb4fdb9e735fafeecf9f7fe7b91b0c7e668c304))
- Spotify playlists list missing songs greyed out, with copy links, and lists remember their sort ([`d14810f`](https://github.com/maxcodl/PaperPlay/commit/d14810f0566d8ff9135bbe2870d1e2caac41897a))
- Home skeletons, steadier covers, swipeable tiles, coloured toasts and a mini player that swipes away ([`f1988d3`](https://github.com/maxcodl/PaperPlay/commit/f1988d3c8c1fe196845d1f1d31119a3d0afb2f70))
- Upload a music folder in place, ask before subfolders, skip songs under 2 MB ([`c4443aa`](https://github.com/maxcodl/PaperPlay/commit/c4443aae0c864b8f0a942cd7d469dd94263d5006))
- Progress for missing and low-quality covers in the tasks list and the notification ([`d8b4613`](https://github.com/maxcodl/PaperPlay/commit/d8b46138c7820eed428410d23de421190b01fc7d))
- Read a song's length from its file header ([`edce335`](https://github.com/maxcodl/PaperPlay/commit/edce335d5e21b5b1cca795a69db79c113afe9fe3))
- Show an update dialog on every launch when a newer release exists ([`0656b1c`](https://github.com/maxcodl/PaperPlay/commit/0656b1c34ceb68a9702f3df83113279bf002be80))
- The in-app logo follows the app theme ([`84afc56`](https://github.com/maxcodl/PaperPlay/commit/84afc56dfc1b917f9657d4a13fd618db5f76d7f9))

### Fixed

- Duplicate delete goes through the Bot API per post ([`a830641`](https://github.com/maxcodl/PaperPlay/commit/a8306414c099e689217ba33db47e8bb45c799a06))
- Windows release bundles a Java 25 runtime so the installer starts ([`5273468`](https://github.com/maxcodl/PaperPlay/commit/5273468b3fdbf33f2069a1cc6a1cf004162f200c))
- Onboarding shows the chosen photo and no false Not ready yet on the bot page ([`0ed267e`](https://github.com/maxcodl/PaperPlay/commit/0ed267ea7b77791e7b3b9ad68184ebad5965b075))
- Uploads use the request shape of the loaded TDLib, run in parallel and send the song length ([`48bf3ad`](https://github.com/maxcodl/PaperPlay/commit/48bf3ad0500c78b66a4da61e8f90ce7489798d8d))
- The Windows release includes TDLib so it can reach Telegram ([`734f350`](https://github.com/maxcodl/PaperPlay/commit/734f3500d0f8dafe5108fe94aeb88d3c11e63dab))
- CI ProGuard reads the JDK 17 classes because the Gradle JDK 25 has no jmods ([`7abe514`](https://github.com/maxcodl/PaperPlay/commit/7abe5148acd33e9f25ad6dbdd090e62a74baec38))
- Setup tells the user to remove an older per-machine install ([`27e0c98`](https://github.com/maxcodl/PaperPlay/commit/27e0c9861fea9d9695bd7fcfd359295429b48362))
- GitHub Windows release uses the same minified build and Inno installer as the release script ([`501cd20`](https://github.com/maxcodl/PaperPlay/commit/501cd20349d674146ff23ea8f624763df8aa8650))
- Package Compose resources on Android so the settings logo no longer crashes ([`cfba237`](https://github.com/maxcodl/PaperPlay/commit/cfba237764ef0308f8aa134c0a3eb4ba18acda74))

### Documentation

- Checklist and readme ([`222d1e9`](https://github.com/maxcodl/PaperPlay/commit/222d1e9b7faaa16e726b4b47599fb6e88de77227))
- Checklist for this round of work ([`163609f`](https://github.com/maxcodl/PaperPlay/commit/163609f461c44a41389e265e1b20270f64ffd95a))
- TDLib is in the repository, CI fixes in the checklist ([`3b2d01e`](https://github.com/maxcodl/PaperPlay/commit/3b2d01eb2b55962758383dad291067ff26278100))
- The update check runs at every launch and shows a dialog ([`ed49815`](https://github.com/maxcodl/PaperPlay/commit/ed49815a2b6b0d395da7a234bdb9640bba8ac9d4))
- Checklist for the settings crash, themed logo and one Windows installer ([`cd3c93e`](https://github.com/maxcodl/PaperPlay/commit/cd3c93e08d2a32d0a02502da9e8460b030307e1c))
- Update the README and the checklist for releases, the updater, About, logout and the merge-back rule ([`cc1ff44`](https://github.com/maxcodl/PaperPlay/commit/cc1ff44979c3a0acc12797453346eab4110ebd94))

**Full changes:** [v1.3.1...v1.4.0](https://github.com/maxcodl/PaperPlay/compare/v1.3.1...v1.4.0)

## [1.3.1] - 2026-11-14

### Fixed

- The in-app logo uses the launcher icon's own plane image instead of a redrawn badge ([`2a81d2c`](https://github.com/maxcodl/PaperPlay/commit/2a81d2c27e2d9ce24579a0c5a4e05413a16fd68f))

**Full changes:** [v1.3.0...v1.3.1](https://github.com/maxcodl/PaperPlay/compare/v1.3.0...v1.3.1)

## [1.3.0] - 2026-11-14

### Added

- Compact About page with drop-down rows for the update channel and installation method ([`111eced`](https://github.com/maxcodl/PaperPlay/commit/111eced1349e77c0374146f8b4b7492336f28acd))
- Real app icon with a plane-hits-the-note animation, animated tour background, About card on Profile ([`32e150b`](https://github.com/maxcodl/PaperPlay/commit/32e150b76cf79e8bc8b51b38bbbbed229596f246))
- Settings grouped under headings with About last; About shows the installation method with Shizuku below ([`d3a9a6b`](https://github.com/maxcodl/PaperPlay/commit/d3a9a6b58c6ded7f81620da2ed3d67f40fa74917))
- Log out options (everything, bot only, account only) and log out with delete all data ([`e84d831`](https://github.com/maxcodl/PaperPlay/commit/e84d8317d34bb094af254f22bd31d46f6e433281))
- Optional Shizuku installer for updates, with permission prompts and toasts ([`84b797d`](https://github.com/maxcodl/PaperPlay/commit/84b797d6e66243b5b935b6c8bd8188d91969604f))
- Install updates on Windows by running the downloaded setup; Linux opens the release page ([`fdb136d`](https://github.com/maxcodl/PaperPlay/commit/fdb136d6158e9e4ff875ea16c7d35a9c1637e3f7))
- Open the install permission screen at once and continue the update when it is allowed ([`e6837b8`](https://github.com/maxcodl/PaperPlay/commit/e6837b891d1ce91bf880132493d3daea3c21eec6))
- Install updates on Android through the package installer, with a permission check ([`bd80e0d`](https://github.com/maxcodl/PaperPlay/commit/bd80e0da076083bdccd3f7fac62176136950cde5))
- About page with update check, update choices and the Made by Max footer ([`69cc5ec`](https://github.com/maxcodl/PaperPlay/commit/69cc5ecf38abbdd21ab2932d0eb7a01bd18304c0))
- Update logic - versions, the GitHub release feed and an update service ([`aede1b0`](https://github.com/maxcodl/PaperPlay/commit/aede1b090413594bc5bd351290aba51b436bb28b))
- Automatic versions, releases and change logs from the commit subjects ([`229efc2`](https://github.com/maxcodl/PaperPlay/commit/229efc24495dba09e543763fd8cf59a93a77f575))

### Fixed

- Import the state delegates the drop-down row needs ([`6d941db`](https://github.com/maxcodl/PaperPlay/commit/6d941db36f74535aea572e27213399b1861f57f6))
- A running Shizuku counts as installed even when the package lookup is hidden ([`928410c`](https://github.com/maxcodl/PaperPlay/commit/928410c84ffb5ca6cea21da9d5523aedc39c2c8c))
- Pass the update service to the Profile screen after the positional arguments ([`ee9b88e`](https://github.com/maxcodl/PaperPlay/commit/ee9b88e703cd75b449c843171eb0de022ae6f888))
- A mention of BREAKING CHANGE in prose no longer counts as a major bump ([`8e1a546`](https://github.com/maxcodl/PaperPlay/commit/8e1a546dbc63732be138eef72115431ee0f57433))

### Documentation

- Checklist entries for logout options, grouped Settings, About and the new logo ([`262f8a1`](https://github.com/maxcodl/PaperPlay/commit/262f8a1faa02a6d366f6398b36167fd8d1554cbf))
- Describe in-app updates and update the checklist ([`bf102a3`](https://github.com/maxcodl/PaperPlay/commit/bf102a3c35826abcb674646858ab3cebf3fe7fd9))
- Rewrite the README, update the checklist ([`4fae430`](https://github.com/maxcodl/PaperPlay/commit/4fae4306dd39237efbf8bc72e43c3370d4953ac8))
- Motion work, CI state, open items ([`5656ac2`](https://github.com/maxcodl/PaperPlay/commit/5656ac287c8e1b0d291ad9804211ef3eaefe2317))

### Other changes

- Smoother UI: press feedback, title and cover crossfades, gliding grids, tabs keep their scroll ([`e650ade`](https://github.com/maxcodl/PaperPlay/commit/e650ade4c3a284dacdcdb84e8e2a1d68aed06548))
- Windows build: also run createDistributable so the zip step finds the app folder ([`a411086`](https://github.com/maxcodl/PaperPlay/commit/a411086213a7720af8ea3fc7aa20257fa0739ab4))
- Desktop motion: sidebar, panel, hover, overlay and tray menu ([`31e6dd5`](https://github.com/maxcodl/PaperPlay/commit/31e6dd52b23c767825302c3879229b32eab0ab89))
- Lists glide, covers fade in, nav pill uses the shared spring ([`15fccc6`](https://github.com/maxcodl/PaperPlay/commit/15fccc6347ee5589d1bb541f0ffd72bfc573c93e))
- Screens slide and fade between pages instead of switching instantly ([`723628e`](https://github.com/maxcodl/PaperPlay/commit/723628ef4e0da077261b9e9993d0bcf2b0a3ac74))
- Full player slides up and down, follows the finger and the back swipe ([`ee60f8d`](https://github.com/maxcodl/PaperPlay/commit/ee60f8d232ed3879ae78263077ef45bbb6e864f6))
- Motion tokens and a Reduce motion setting ([`100b17d`](https://github.com/maxcodl/PaperPlay/commit/100b17d91eb427b7348ceb81b27037eaf1699fc9))
- Announce each paired device once per run, not every 20-second dial ([`79a694d`](https://github.com/maxcodl/PaperPlay/commit/79a694d491d6c92cc5bdb2b53430b05b895c3eb9))
- Windows build: a missing TDLib release no longer fails the step ([`966e52b`](https://github.com/maxcodl/PaperPlay/commit/966e52b93938c2e5afe948b7e95da51ca7289343))
- Build the Android debug and release APKs and the Windows and Linux apps ([`056120b`](https://github.com/maxcodl/PaperPlay/commit/056120b8fe1bf84231a6911d9827285dd6415383))
- Workflow reads the signing secrets under the names the other repo uses ([`c9fed95`](https://github.com/maxcodl/PaperPlay/commit/c9fed953de14f17f3ddeb61bb2d33b10e18e7d86))
- Respect upload back-off, count real listening time, refuse delete without a main chat; update docs ([`b9e70bc`](https://github.com/maxcodl/PaperPlay/commit/b9e70bc482032339ee6c1accbd7846428ff8860a))
- Restore while connected: shut everything down first and wait for TDLib's receive loop ([`d2457e8`](https://github.com/maxcodl/PaperPlay/commit/d2457e8dc2598e2c6d50f1738daf552e83ce2e25))
- Checklist: audit of what the code contains ([`42d9aae`](https://github.com/maxcodl/PaperPlay/commit/42d9aaec2ecc958ec9a391015c62a238179b7783))
- Lock the release-group cache and time out idle loopback logins ([`42aa3f6`](https://github.com/maxcodl/PaperPlay/commit/42aa3f6985a920e5307947f423b969a17244b2ac))
- Fix keep-running setting, pairing lockout counters, shared import race and range parsing ([`b3001cf`](https://github.com/maxcodl/PaperPlay/commit/b3001cfc84b5e6c4282d7f561e0c86abcce93658))
- Workflow builds only the Android debug APK for now ([`691a094`](https://github.com/maxcodl/PaperPlay/commit/691a09470a396d8162e34f8c816ba3364464b4a9))
- Backup: background and standby settings follow the layout choice ([`fa77b73`](https://github.com/maxcodl/PaperPlay/commit/fa77b7307975eeae71feb13ec3c832d83e18ea1c))

**Full changes:** [e7a6417...v1.3.0](https://github.com/maxcodl/PaperPlay/compare/e7a6417...v1.3.0)
