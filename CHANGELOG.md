## 1.29.0 — 2026-12-27

- New languages: Dutch, Polish, Indonesian, Japanese, Korean, Turkish, Vietnamese and Greek. All texts are translated, 16 languages in total. Players get the language of their Minecraft client automatically or pick one with `/language`. Vystorm Core 0.92.0 has the same languages for its own menus and the language selection.

## 1.28.0 — 2026-12-26

- Needs Vystorm Core 0.91.0 or newer.
- YAML error handling for config.yml, alerts.yml and auctions.yml now comes from Vystorm Core. A broken file is still left unchanged and named with its line and column; a broken alerts.yml or auctions.yml is copied aside before the next change writes it, and if that copy cannot be made, the file is not written.

## 1.27.2 — 2026-12-26

- `/estates create <name> <rent|buy> <price>` only accepts `rent` or `buy` (or their translated words). A typo such as `byu` used to create a rental plot without a word; now it shows the usage line and creates nothing.

## 1.27.1 — 2026-12-22

- config.yml: every setting now has a short explanation in plain English, which the config editor (/vadmin config) shows as well. No setting, default or behaviour changed, and an existing config.yml is kept as it is.

## 1.27.0 — 2026-12-20

- Plot menu (/estates menu, "My plots"): the buttons start with what you use most. Extend, Go there and Show border come first, then members, guests and roles, and "Give up" or "Sell back" is last. Members see Go there and Show border before "Leave membership".
- New "Greeting" button for plot owners in the plot menu (screen and chest). It opens a text field with the current welcome line, and saving an empty line removes it. It does the same as /estates greeting and only shows when greetings work on the server.
- Plot and offer pages no longer show "Plot NAME" a second time under the page title, and the members page no longer has a "Members" line under "Members of NAME".
- Offer details in the plot market screen show the price and the number of blocks only once, in the Price and Blocks rows. The text below keeps the rest (rent period, who offers it, width × length and height, where it is). The chest menu lore is unchanged.
- The tab back to the main menu in "My plots" and in the plot market is now just "Hub" instead of "Back to /vmenu".
- Shorter labels in the info lists, so they are no longer cut off: "Blocks" instead of "Area (blocks)" on offers, "Frees on" and "Freed" instead of "Freed for inactivity on/Freed for inactivity" in the admin plot settings, and shorter rent, owner and paid-until labels in French, Italian, German, Portuguese and Russian.

## 1.26.0 — 2026-12-17

- Plot members are known to other Vystorm plugins (Vystorm Core 0.88.2): Vystorm Paddock lets them handle the owner's animals there. Guests and players with a single role are not included. Switch it off in Paddock (`region-members.enabled`).
- Inside: the code is split into smaller parts by feature, the way Vystorm Core is. Apart from the points above, commands, permissions, configs and saved data stay the same.
- Requires Vystorm Core 0.88.0 or newer.

## 1.25.0 — 2026-12-16

- Hoppers and hopper minecarts outside a plot (or in another plot) can no longer pull items out of chests inside it; a hopper inside the plot may still push items out. Switch: `protection.hoppers` (on).
- Endermen, withers, ravagers, the ender dragon and zombies breaking doors change no blocks inside plots, and a stranger's arrow breaks no decorated pot or chorus flower there. Sheep and rabbits keep eating as usual. Switch: `protection.mob-grief` (on).
- A fishing rod can no longer pull animals, armour stands or minecarts out of someone else's plot, and blasts (creepers, TNT, beds, respawn anchors) leave armour stands, item frames and paintings in plots alone when `protection.explosions` is on.
- Inactive owners: when a plot is freed for inactivity, its owner and members are remembered. `/estates admin` shows when an owned plot will be freed and, for a freed plot, who had it; the new **Give back** button returns it to them (a rented plot gets one period free). The backup is dropped as soon as somebody else takes the plot.
- Runs on Folia: protection, signs, holograms, plot edges, snapshots and rebuilds, the set-up bar and the automatic grid and detection work there; block work is done by the part of the world it belongs to.
- Requires Vystorm Core 0.88.0 or newer.

## 1.24.3 — 2026-12-12

- `/estates remove PLAYER` on someone who has no access to the plot now says so, instead of claiming they were removed and sending them an "access revoked" note.
- `/estates add` on the plot's own owner is refused with a short hint, so the owner no longer shows up in their own member list.
- Fixed a grammar mistake in the Brazilian Portuguese "may no longer build" message.

## 1.24.2 — 2026-12-10

- Everything is on by default again (with Vystorm Core 0.85.0 or newer): a new install starts with all features on, exactly as shipped, and there is no "click to set it up" line any more. Switch off what you do not want in `/vadmin features VystormEstates` or in the setup wizard (`/vadmin setup VystormEstates`), which is now optional. Noisy chat messages are off by default. A server that installed this plugin with Core 0.84.0 and never changed it gets its features switched on once when Core 0.85.0 starts; anything you chose yourself stays as it is.
- The chat line with a [Show offer] button when you walk into a plot on offer (`market.enter-button`) is off on new installs and when the key is missing; the offers are always in /estates market.

## 1.24.1 — 2026-12-07

- Requires Vystorm Core again (the no-Core Lite mode was removed).
- Event announcements now show in the world instead of chat. Existing servers are switched once on update; set `auctions.announce: true` to get the chat line for new auctions back.

## 1.24.0 — 2026-12-06

- **Set-up bar** (`/estates createbar`, admins): your hotbar becomes the plot tools, like Arena's build mode. Corner 1 and corner 2 mark the plot (glass markers and an outline only you see), the price is typed in a dialog, the sign point marks an existing sign or a free spot where a sign is placed, and the selector switches between rent and buy (sneak or left-click for rent period and how far ahead tenants may pay). The settings tool opens all settings at once, or the settings menu of a plot you click. Create checks the area and asks first; undo takes back the last step, also a plot you just created while nobody owns it. Your inventory is stored and comes back when you leave, quit, die, on reload and after a restart.
- **Plot settings menu** for admins: area, owner, mode, price, rent terms, members and signs at a glance; change the price, switch rent and buy or change rent terms (free plots), set or clear the owner, open the members, turn auto-renew on or off, remove a greeting, withdraw a resale offer, show the border, teleport or delete. Vystorm Screen with a chest menu where screens are not available.
- **`/estates` hub**: bare `/estates` now opens a map of the plots around you (Core 0.76.0 or newer; older Cores show the list only) and the nearby plots with their state and distance, with teleport, the offer of a free plot, your plots and the market. `/estates tp PLOT` teleports directly. Teleports need `vystormestates.teleport` and wait `hub.teleport-cooldown` (30 seconds) between uses. With `hub.enabled: false`, bare `/estates` opens your plot menu as before.
- **`/estates admin`**: every plot with its state, owner or price; open its settings, teleport, show the border, or start the set-up bar, grid or detection.
- With Vystorm Core 0.81.0 or newer the set-up bar asks Core to hide its hub compass while you use it, so the Cancel barrier stays visible in slot 9 and your own hub item setting is never changed. Older Cores keep the previous workaround.
- **Automatic grid** (`/estates auto SIZE [ROAD] [ROAD-BLOCK] [BORDER-BLOCK]`): plots like PlotSquared over the selected area, with roads and a border next to the plots. A particle preview first; `apply` lays the roads a few columns per tick and creates the plots, `undo` puts every block back and deletes the plots that still have no owner. Cells that overlap existing plots are left out.
- **Plot detection** (`/estates detect`): reads the loaded world around you (or the selected area) and proposes plots around existing buildings (with a margin, roads kept outside) and on flat, dry ground, plots next to roads first. Accept or skip each proposal in a menu, or accept all.
- **Border particles**: plots near a player show particles three blocks high along their border, coloured by state: free, for sale, rented, sold and your own. Colours are set in `edges.colors`; only the near part of a border is drawn, with a per-player limit.
- **Plot holograms**: a floating text at one plot corner shows the owner's name, or "Available" with "For sale" or "For rent" and the price. It is never saved with the world and disappears when nobody is near.
- New switches, all on by default and listed in `/vadmin features`: `setup-bar.enabled`, `hub.enabled`, `admin-menu.enabled`, `auto-grid.enabled`, `auto-detect.enabled`, `edges.enabled`, `holograms.enabled`. Texts in all seven languages. Existing `config.yml` values and `estates.yml` are unchanged.

## 1.23.2

- Paid signs show a confirmation. Rent warnings and expiry notices reach offline tenants. Failed renewals hold the plot for recovery, and a rent increase needs acceptance. Refunds use the recorded payments.
- Auctions reserve ownership slots, preserve unpaid refunds and show the actual time remaining. Admins can resolve active auctions after switching off new ones. Rental winners and resale sellers receive itemized receipts.
- Rebuilds resume after a restart or world unload. Players can take a rebuilt plot after its availability notice. Snapshots can cover a chosen height and retain sign text. New baselines clear outgoing tenants’ container contents.
- Players can keep market filters and mute offers, greetings or auction announcements. Plot visits check for a safe landing. Guest pickers respect duration limits and shortening an active visit shows both deadlines.
- Repairing plot storage and reloading restores editing. Retired signs are cleared when their chunks load. Tutorial visibility updates on reload.

## 1.23.1

- Owners can review refunds and block restoration before giving up a plot. Transfers name the recipient and explain which access rights are cleared. Members can leave from My plots, and owners can change individual access roles and page through guests.
- Anyone can browse the market. Players can bid on auctions, manage plot watches and price alerts, and return to the Core hub from either overview.
- Admins can select corners and preview a new plot from the Estates entry in /vadmin. Delete, reset and restore show a preview. Console users repeat the plot name to confirm.
- Owner command suggestions now show plots the player can manage, including rental-only suggestions for extend and auto-renew.

## 1.23.0 — 2026-12-03

- Estates now starts in Lite mode when Vystorm Core is missing, disabled or older than 0.65.0. To offer a free plot, an admin writes `[estate]`, a new plot name and `rent` or `buy` on the first three lines of a sign. The plot covers the sign's entire chunk, from the bottom of the world to the top.
- Players right-click the sign to claim the plot or extend a seven-day rental, up to 30 days ahead. Owners keep their plots across restarts and when Core returns. Lite protects against other players placing, breaking and using blocks. Paid transactions, auctions, menus and the full set of protections need Core.

## 1.22.0 — 2026-11-29

- In Vystorm Protect's **Plugins** menu, you can now block plot creation where the admin stands or silence plot entry messages and market buttons for players in an area. These controls need Vystorm Core 0.74.0 or newer and Vystorm Protect. Without them, Estates works as before and still supports Core 0.65.0.

## 1.21.0 — 2026-11-27

- Temporary guests have a menu now: the plot page of `/estates menu` has a new **Guests** button (owners and admins with bypass). It lists the active guests with the time they have left, each with a remove button that asks first, and **Add guest** with the choice 1 hour or 1 day. Nobody has to type `/estates guest PLAYER 1h` any more; the menu runs the same code, with the same limits (`guests.max-duration`, `guests.max-per-plot`) and messages.
- **Add guest** opens Vystorm Core's player picker (online, nearby, recent and search; the plot's owner and permanent members are left out) on Core 0.71.0 or newer, and comes back to the guests list. With an older Core it asks for the name in a text window. Works as a Vystorm Screen and as a chest menu (Spigot, Paper 1.20.6, screens off); in the chest the clock switches between 1 hour and 1 day and a click on a head removes that guest.
- `/estates guest` and `/estates guests` stay as they were; the command still takes any duration up to `guests.max-duration`.
- Still runs with Vystorm Core 0.65.0 or newer. `estates.yml` and `config.yml` are unchanged.

## 1.20.0 — 2026-11-22

- Two new rankings: `estates:plots`, the players with the most plots (bought or rented), and `estates:area`, the players whose plots cover the most ground, counted in blocks (width times length). Vystorm Boards shows them on a board with `{type: top, source: "estates:plots", rows: 10}`, and the same values are placeholders, for example `%vystorm_estates_top_plots_1_name%` and `%vystorm_estates_rank_area%`. They are counted from the plots that `estates.yml` already holds, so players who are offline are listed from the first start. Only names and numbers are shown, never a plot's name or position.
- The rankings need Vystorm Core 0.67.0 or newer, and Vystorm Boards 1.21.0 or newer to show them on a board. The plugin itself still runs with Vystorm Core 0.65.0 or newer; with an older Core it offers no rankings and everything else works as before.
- New switch `rankings.enabled`, on by default and listed in `/vadmin features` as "Rankings" in seven languages. Off, or with `plots.enabled` off, the rankings are not offered; the change applies at once without a restart.
- The file format of `estates.yml` is unchanged.

## 1.19.2 — 2026-11-20

- `/estates snapshot` no longer stops the server for a moment on large plots. The plot's chunks are copied a few per tick, and reading the blocks, packing and writing the file happen in the background; the reply "snapshot saved" comes when the file is written.
- Snapshot files keep their format, so 1.19.1 reads them as before. A snapshot that is still being taken when the server stops is not saved; the plot keeps its previous snapshot.

## 1.19.1 — 2026-11-20

- A `config.yml` with a YAML syntax error is no longer overwritten when the plugin starts or on `/estates reload`. The file stays exactly as it is, the console names the line and column of the error, and `/estates reload` answers with the same position and keeps the last working settings until the file is fixed.
- A broken `alerts.yml` or `auctions.yml` is no longer replaced by an empty file: the plugin leaves it as it is and, before it next has to write that file, copies the old one to `alerts.yml.broken-<date>` or `auctions.yml.broken-<date>` (named in the console), so running bids and alerts can be recovered.
- `/vadmin features` shows every switch of the plugin with a readable name in the admin's language, for example "Liquid and piston borders" and "Offer button on entering", instead of a name built from the config key. The names exist in all seven languages.
- `/estates greeting` says which switch it needs when greetings cannot be shown: a greeting appears with the enter message, so with `enter-messages` or `regions.enabled` off the command answers "This needs “Enter messages” (enter-messages), which is switched off on this server." and saves nothing. Before, it saved a greeting nobody would see.
- README: names `/estates restore PLOT` and the platforms the plugin was tested on (Paper and Purpur 26.2, Paper 1.20.6, Spigot 26.2).

## 1.19.0 — 2026-11-18

- Requires Vystorm Core 0.65.0 or newer. Update Core before you update this plugin.
- Every feature can now be switched on and off in `config.yml`. All switches are on by default, so a server that updates keeps working as before; the new keys are added to your existing `config.yml` with their comments. Each switch is listed in Core's `/vadmin features` with a one-line description in seven languages and applies at once, without a restart (only `tutorial.enabled` needs one).
  - The whole plugin: `plots.enabled`. Off: plots protect nothing, signs and menus do not react, rents do not run out and auctions do not end, the plots leave Core's region register, and every `/estates` command except `reload` is switched off. Plots and all their data stay saved.
  - Renting and owning: `signs.enabled`, `plot-limit.enabled` (off: no limit), `leave.enabled` (leave and sell with refund), `auto-renew.enabled`, `rent-warnings.enabled`, `transfer.enabled`, `inactive-owners.enabled`.
  - Protection and access: `protection.enabled` (the plot protection itself), `members.enabled`, `guests.enabled`, `roles.enabled`. While members, guests or roles are off they have no access; the lists stay saved.
  - Market and offers: `market.enabled` (the plot market, its menu entries and the chat button), `teleport.enabled`.
  - Information: `info.enabled` (`/estates info`, `/estates list`, sneak-click on a sign), `border.enabled`.
  - Other: `snapshots.enabled` (`/estates snapshot` and `/estates restore`), `regions.enabled` (Core's shared region register; enter messages, greetings and the market chat button need it), `tutorial.enabled` (needs a restart).
  - Keys that already existed keep their names and are now listed as switches too: `protection.unowned-plots`, `protection.explosions`, `protection.fluids-and-pistons`, `enter-messages`, `plot-menu`, `resale.rented-plots`, `market.show-distance`, `market.enter-button`, `auctions.announce`, `snapshots.restore-when-freed`.
- A switched-off feature answers one shared message, "This feature is switched off on this server.", its subcommands are hidden from help and tab completion, and its buttons disappear from the plot menu, the market and the Core player menu.
- Tab completion and help follow a switch at once, without registering the command again.
- Placeholders: the plugin registers its values with Vystorm Core under the namespace `estates`: plots owned and the plot limit of a player, and the name, owner, mode, price, rent end, time left, members and owner check of the plot the player stands in, plus all and free plots. Examples: `%vystorm_estates_plot_owner%` (owner of the plot the player stands in) and `{estates:plots_owned}`. They work wherever Core or PlaceholderAPI resolves placeholders; `/vadmin placeholders estates` lists them. While `plots.enabled` is off they are empty.
- The off messages of auctions, alerts, resale, greetings and the plot menu are now the shared message.

## 1.18.0 — 2026-11-17

- Requires Vystorm Core 0.64.0 or newer. Update Core before you update this plugin.
- The order in which Vystorm plugins react to the same event is now set in one place, Vystorm Core (`event-order` in Core's `config.yml`). Plot protection (building, use, containers, buckets, damage, vehicles, explosions, liquids and pistons) now denies before other plugins act.
- Lighter on the server: the plot protection checks for signs and containers no longer copy the whole block state on Paper.
- License: GPL-3.0 from this version. Earlier versions stay under the MIT License.

## 1.17.0 — 2026-11-16

- `/estates info <plot>` now also shows the running auction of that plot: current bid, next minimum bid and time left, the same line as in `/estates auction`. Nothing changes when the plot is not up for auction or auctions are switched off.

## 1.16.0 — 2026-11-15

- Rebuild the plot overview, plot details, members, market browser and offer details as Core Panels with selection, paging and market filters.
- All five chest screens remain available as fallbacks on older Core or when panels cannot open. No item-transfer menus are present.

## 1.15.1 — 2026-11-14

- Fixed: `/estates info` from the console without a plot name now says to run it in game instead of answering nothing.

## 1.15.0 — 2026-11-12

- Plot auctions: admins put a free plot up for auction with `/estates auction start <plot> <hours> [minimum]`; players bid with `/estates auction bid <plot> <amount>` and see every auction with `/estates auction`. The highest bid is held back and returned when someone outbids you (chat or Core inbox). A bid in the last minutes extends the auction a little. At the deadline the highest bidder gets the plot automatically (rent plots: the first period); without bids it stays free. While an auction runs the plot cannot be taken from its sign or the market. Settings under `auctions`, also in the first-run setup.

## 1.14.0 — 2026-11-11

- Plot alerts: `/estates alerts watch [plot]` watches a plot, `/estates alerts price <amount>` sets a price limit. When a watched plot becomes free or goes up for resale – or any plot within your limit does – you get a clickable message that opens it in the market, and with Vystorm Core 0.55.0 an inbox note if you were offline. Stored in `alerts.yml`.

## 1.13.0 — 2026-11-11

- Short tutorial in the main menu (/vmenu → Tutorials) in all seven languages.
- Unknown player messages now say what to do.

## 1.12.0 — 2026-11-10

- First-run setup: when the plugin is installed for the first time, admins answer a few questions or take the recommended settings, with a preview before anything is saved (needs Vystorm Core 0.54.0 or newer).
- All settings, including extra configuration files, appear in Core's new `/vadmin config` menu.

## 1.11.1 (2026-11-08)

- Preserve rent durations to the second, prevent expiry overflow, and grant a full renewal period after server downtime.
- Recheck purchase and teleport permissions, reject purchases in unloaded worlds, and keep ownership when a refund or seller payout fails.
- Protect both halves of double chests and stop fluids and pistons from crossing plot borders in either direction.
- Allow documented nested plots; keep their blocks safe during parent restores and prevent purchases while a plot is being restored.
- Handle damaged snapshots, unloaded worlds, invalid prices and date settings safely; preserve duplicate plot records for repair.
- Keep all plots and members reachable in menus, handle empty market price filters, and omit unloaded worlds from market completion.
- Release player selections on disconnect, allow roles immediately after guest expiry, preserve plots with unknown activity history, and supply missing failure messages in all seven languages.

## 1.11.0 (2026-11-07)

Add independent plot roles through `/estates role <player> <visitor|container|build> <on|off> [plot]`, `/estates roles [plot]` and the plot menu's access-role editor. Only the current owner or a player with the existing bypass permission can manage roles; role holders never gain plot management rights.

Visitor access permits doors, gates, buttons and pressure plates. Container access permits opening and using containers, including inventory holders on entities. Build access permits block and decoration changes; breaking a container also requires container access, so a builder cannot bypass the separate storage right by collecting its drops. Visitor interaction does not grant use of the held tool/item. Role changes immediately affect already-open container clicks and drags.

Owners, existing permanent members and unexpired temporary builders retain their previous full access. Roles apply only to non-members without temporary builder status and are independent grants, not deny overrides. There are at most 50 role holders per plot. Existing public walking/entry behavior is unchanged. Role records are saved in the existing `estates.yml`; security changes wait for older queued snapshots and are written before confirmation, with rollback on write failure. Transfer, sale, expiry and owner removal clear the grants. No new economy or ownership system is introduced.

## 1.10.0 - Spigot and CraftBukkit compatibility

- Require Vystorm Core 0.51.0 or newer.
- Use portable sign text, inventory metadata and shared platform messaging while retaining the existing plot data.
- Validation: 68 automated checks (0 skipped), plus combined startup, listener registration and Core diagnostics/help on official Spigot26.3 and CraftBukkit26.3.

## 1.9.0 (2026-11-06)

- Add complete French (`fr`), Brazilian Portuguese (`pt_br`), Italian (`it`) and Russian (`ru`) language bundles. Minecraft client locales and the Core language selector choose them automatically.
- Validate packaged language keys, placeholders, formatting and tutorial coverage in server-loader tests.

## 1.8.0 (2026-11-05)

- Plot information now includes its world and both inclusive XYZ boundary corners, in English, German and Simplified Chinese.
- Preserve invalid plot records when saving other plots, and reserve their names against accidental replacement. A malformed `plots` root disables saving and keeps the file unchanged. Invalid records remain inactive and are logged for manual repair; this does not reconstruct their protection.

## 1.7.0 (2026-11-03)

- Runs on Paper 1.20.6 – 26.x. Java 21 bytecode and minimum API 1.20.6; use the Java runtime required by the server.
- Requires Vystorm Core 0.48.0+: confirmations and member/resale prompts use its portable dialog interface. Servers without native Paper Dialogs use chat; newer servers retain native dialogs. No Estates feature is disabled. Snapshot restoration skips blocks/states unavailable on the running server.
- Inventory protection and chest menus use portable inventory-event access, avoiding the InventoryView class/interface change between Paper versions.
- Offline `compat1206` compilation and `test1206` runtime compatibility tests are part of `check`; tests cover Core feature detection, native/chat selection and menu drag protection.

## 1.6.0 (2026-11-02)

- New: temporary plot guests. Owners grant building and container access with `/estates guest PLAYER DURATION [plot]`, revoke it with `off`, and list active deadlines with `/estates guests [plot]`. Guests have no plot management rights and do not count towards owner inactivity. Access expires at the deadline, including time spent offline; deadlines are saved in `estates.yml` and cleared on transfer, resale or freeing a plot. Permanent membership is never shortened; adding a member removes their guest timer, removing a member also revokes guest access.
- Config: `guests.max-duration` (7d) and `guests.max-per-plot` (10), added to existing configs automatically. Limits affect new grants; existing deadlines stay unchanged. Uses `vystormestates.use` and the existing owner/bypass checks. English, German and Simplified Chinese commands and messages.
- Duration parsing now rejects numeric overflow, so oversized durations cannot wrap around and bypass the guest limit.

## 1.5.0 (2026-11-02)

- New: `/estates resign [plot]` lets members leave another player's plot without waiting for its owner. Building access is removed immediately and the membership change is saved; ownership, rent, other members and resale offers stay unchanged. Without a name it uses the plot you stand in; tab completion suggests your memberships. Uses `vystormestates.use`, with German `austreten` and Chinese `退出成员`. Owners are directed to `leave` or `sell` instead.

## 1.4.0 (unreleased)

- New: plot greetings. Owners set a welcome line for the plot they stand in with `/estates greeting TEXT` (German `begruessung`, Chinese `欢迎语`; `off` removes it). Players walking into the plot see it in the action bar next to the owner's name, e.g. "Bakery – Alex: Fresh bread daily!". Plain text, at most `greetings.max-length` characters (64); cleared when the plot changes hands (rent ended, sold, transferred, resold). Config `greetings.enabled` (default on).

## 1.3.0 (unreleased)

Needs Vystorm Core 0.45.0.

- Simplified Chinese (zh_cn) translation
- `/estates` now runs through Vystorm Core's command system: subcommands, keywords (`free`, `mine`, `rent`, `buy`, `off`, `full`), help, tab completion and error messages in the player's language (`/estates markt`, `/estates liste frei`, `/estates 市场` work next to the English names for everyone), a clickable `/estates help` (`hilfe`, `帮助`), a "did you mean" for typos and an entry in `/vhelp`. New localized root commands `/grundstuecke` and `/grundstücke` (German) and `/地产` (Chinese) from the language files (`commands.estates.*`); which languages are active is set server-wide in Core (`commands.localized-aliases`). `/estates`, `/estate`, every English subcommand, bare `/estates` (plot menu), the console admin commands and the menu buttons work as before. The command is no longer declared in plugin.yml.

### Fixed

- Large plot lists made every change lag the server: each rent, purchase, price change or admin command wrote the whole `estates.yml` (YAML conversion and disk sync) and rebuilt every plot region on the server thread, about 20 ms per change with 500 plots and 390 ms with 5,500. The file is now written on a background thread (saves that pile up are merged into one write of the newest state, `/estates reload` and server stop wait for it) and only changed plots rebuild their region; 5,500 plots now cost about 15 ms per change.

## 1.2.0 (2026-10-30)

- New: plot menu. `/estates menu` (also plain `/estates` in game and the Vystorm Core main menu, category Economy) lists your plots and the plots you are a member of. One click opens a plot page with buttons to extend, switch auto-renew, manage members (heads to remove, name prompt to add), show the border, teleport there (`vystormestates.teleport`), resell and give up/sell back with a confirmation that shows the refund. Every button runs the same checks as the command. `plot-menu: false` switches it off (bare `/estates` then shows the help again).
- New: players sell plots to each other. `/estates resell PRICE [plot]` (or the menu button) offers your plot; the sign shows "Resale" with the price, the plot appears in `/estates market` and walking in shows the offer. A buyer clicks the sign and confirms in a dialog: the buyer pays, the plot changes hands (members and auto-renew reset, a rented plot keeps its paid time) and the seller gets the money, also while offline. `/estates resell off` takes the offer back. Config `resale.enabled`, `resale.rented-plots`, `resale.tax` (share the server keeps), `resale.max-price`; permission `vystormestates.resell` (everyone). Needs Vault. Existing `estates.yml` files load unchanged.
- New: plot market overview. `/estates market` (also the button in `/estates`, the Vystorm Core main menu entry "Rent/buy plots" in Economy, and a [Show offer] chat button when walking into a free plot or a player offer) now has tabs (all / rent / buy / from players), world, price and size filters, five sort orders (price, size, distance, newest, rent period) and pages. Each plot shows type, price and terms, size with area and height, world, coordinates, distance and direction, members and whether a snapshot rebuilds it.
- New: rent or buy from the market. A plot's detail page has a rent/buy button with a confirmation showing price and period, running the same purchase as the sign (limits, Vault payment, resale hand-over), plus border particles and teleport to the sign. `/estates market PLOT` opens a plot's page directly.
- Config `market.sort`, `market.page-size`, `market.show-distance`, `market.price-steps`, `market.size-small`, `market.size-large`, `market.enter-button`.

Fixed (before release):

- Turning `resale.rented-plots` off later left rented plots that were already on offer for sale, and they could still be bought. Such offers are now withdrawn on start and on reload (console line, signs update), and a purchase dialog answered after the change is refused.
- An unreadable `estates.yml` (for example after a hand edit with a YAML error) loaded as "no plots" and was overwritten by the next rent, purchase or change, so every plot, owner and member was lost. The file is now moved aside as `estates.yml.broken-<date-time>`, the console explains how to restore it, and plots are not saved until the next restart.

## 1.1.0 (2026-10-29)

- New: inactive owners lose their plots. `inactive-owners.free-after` (e.g. `60d`, default `"0"` = off) frees a rented or bought plot without refund when neither the owner nor any member was online for that long; the sign updates, a saved snapshot is restored and the console logs it. Players the server has never seen are never treated as inactive.
- Fixed: owners with several rented plots were only warned about the first one that was about to run out; the warning now comes once per plot. Tab completion now also offers plot names for `show`, `autorenew`, `snapshot` and `restore`.
- Player menu: standing on your own plot, add the clicked player as member or remove them again, same as `/estates add|remove` (needs Vystorm Core 0.43.0, sneak + right-click a player with an empty hand).

## 1.0.1 (2026-10-28)

- Registers itself for the Vystorm Core update check (Core 0.40.2+); older Cores are unaffected.

# Changelog

## 1.0.0 (2026-10-28)

- First release: cuboid plots without WorldGuard, rent per period or buy, Vault payments, live signs, extend by click, members, leave and sell with refunds, automatic expiry with warning, plot limit per permission, built-in protection (blocks, containers, buckets, entities, explosions, fluids, pistons), English and German messages.
- Built on Vystorm Core: Core language system (`lang/en.yml`, `lang/de.yml`), in-game config editor (`/vadmin config`), Core task groups and atomic file writes. Plots are published in Core's shared region register (kind `estate`).
- Market menu with teleport to the sign, automatic renewal from the balance, plot snapshots restored when a plot becomes free, `/estates show` border (Core particle paths), `/estates transfer`, enter messages through Core region events.
