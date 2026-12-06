# Vystorm Estates

**Rent and sell plots with signs. No WorldGuard needed.** Mark an area, create a plot, put up a sign: players review the price and rental deadline before buying or extending, invite friends and get a refund when they leave. Rents run out on their own and the plot goes back on the market.

- Plots are cuboids, by default from bedrock to sky (only the ground area matters). Overlaps are refused; nested plots work (the smaller one wins).
- Rent per period (`7d`, `12h`, `2w` …) with a maximum time ahead, or buy once. Prices through Vault, so any economy plugin works (also XPVaultEconomy). Free plots work without Vault.
- Sign shows the state live: for rent/sale with price, or tenant and end date. Right-click to review a purchase or extension. Sneak and right-click to see plot information.
- Built-in protection: only owner and members build, use doors, chests, buttons, buckets, frames and armour stands. Unowned plots stay locked, explosions spare plots, water, lava and pistons cannot cross plot borders (each can be switched off).
- Owners: `/estates add|remove <player>`, `extend`, `leave` (refund of unused time), `sell` (refund share of the price), `info`, `list free|mine`.
- **Leave a membership:** `/estates resign [plot]` removes your own membership and building access from someone else's plot, even while the owner is offline. Omit the name for the plot you stand in; tab completion lists your memberships. Owners must still use `leave` or `sell` to give up a plot. German: `austreten`; Chinese: `退出成员`. No new config keys.
- **Temporary guests:** `/estates guest PLAYER DURATION [plot]` gives a helper building and container access (e.g. `2h` or `1d`); `/estates guest PLAYER off [plot]` revokes it and `/estates guests [plot]` lists active guests with deadlines. Omit the plot to use your current location. Rights expire even while offline and survive restarts; guests cannot manage the plot and do not prevent inactivity reclamation. Guest grants use a deadline measured from now. Shortening an existing grant requires confirmation. Adding them as a permanent member removes the timer; `remove` revokes both kinds of access. All guest rights are cleared on ownership changes. German: `gast`, `gaeste`; Chinese: `访客`, `访客列表`. The plot page of `/estates menu` has a **Guests** button (1.21.0): the active guests with their time left and remove, and **Add guest** for a duration within the configured maximum through Vystorm Core's player picker (Core 0.71.0 or newer, else a name prompt).
- Greetings: `/estates greeting Fresh bread daily!` sets a welcome line that players see in the action bar when they walk into your plot (`off` removes it).
- **Plot hub (1.24.0):** bare `/estates` opens a map of the plots around you (Core 0.76.0 or newer; otherwise the list only) and the nearby plots with their state (free, for sale, rented, sold, yours) and distance: teleport there, open the offer of a free plot, your plots or the market. `/estates tp PLOT` teleports directly (`vystormestates.teleport`, `hub.teleport-cooldown` between teleports). With `hub.enabled: false` bare `/estates` opens the plot menu as before.
- **In the world (1.24.0):** plots near you show coloured particles three blocks high along their border (colours by state in `edges.colors`) and a floating text at one corner with the owner, or "Free" and the price.
- **Plot menu:** `/estates menu` (or or the Vystorm Core main menu → Economy → My plots) shows all your plots and the plots you are a member of. Click one for buttons: extend, auto-renew on/off, members (click a head to remove, type a name to add), show border, go there, sell to a player and give up — with a confirmation that shows your refund. No commands to remember.
- **Sell plots to other players:** `/estates resell 500` (or the menu button) puts your plot up for sale. The sign switches to "Resale 500", the plot shows up in `/estates market`, and players walking in see the offer. A buyer clicks the sign and confirms; the money goes straight to the seller, even while offline. Rented plots can be passed on with their remaining paid time (switchable), the server can keep a tax share, and a maximum price can be set. `/estates resell off` takes the offer back.
- Player menu (Vystorm Core): stand on your plot, sneak + right-click a player with an empty hand and add or remove them as member with one click.
- Every plot is published in Vystorm Core's shared region register (kind `estate`, owner, rent/buy), so other Vystorm plugins know who owns a spot.
- **Plot market:** `/estates market` shows every plot for rent, for sale and from players in one menu, with filters, sorting and pages. Rent or buy right there; see below.
- **Auctions:** an admin puts a free plot up with `/estates auction start <plot> <hours> [minimum]` and cancels it with `/estates auction cancel <plot>`. Players see all running auctions with `/estates auction` and bid with `/estates auction bid <plot> <amount>`. The highest bid is held back from the bidder and returned when someone outbids them; a bid shortly before the end extends the auction a little, and at the deadline the highest bidder gets the plot (a rent plot starts with its first period). Settings are in the `auctions:` section of `config.yml`.
- Auto-renew: `/estates autorenew` pays the next period from the owner's balance when the rent runs out, even while offline.
- Snapshots can cover the plot or a chosen height range with `/estates snapshot PLOT min-y max-y`. New snapshots retain sign text on both sides and restore containers empty. The capture reports unsupported states, stored items and decorations before replacing the baseline. Earlier block-only snapshots remain readable. A pending rebuild reserves the plot across restarts and world unloads.
- Use `/estates notices offers`, `greetings` or `auctions` to toggle those announcements independently. Bid receipts and tenant warnings are delivered separately.
- If an auto-renewal fails, the tenant has 24 hours to recover. A payment outage continues to hold the plot. A price increase requires the tenant to accept it through a manual renewal or by enabling auto-renew at the new price.
- Failed auction refunds stay in `auctions.yml`. If Vault returned an uncertain outcome or the server stopped during a deposit, reconcile the refund ID and amount against the provider ledger. While Estates is stopped, remove a verified paid entry or set its `processing` flag to false after verifying it is unpaid. An invalid bidder row is preserved until repaired. Use `/estates reload` after repairing storage.
- `/estates show` draws the border with particles, `/estates transfer PLAYER` hands a plot over, walking into a plot shows owner or price.
- Plot limit per player through `vystormestates.limit.<n>`; owners are warned before their rent ends.
- Inactive owners: with `inactive-owners.free-after: 60d` a plot goes back on the market when neither owner nor members were online for 60 days (off by default).
- Admins: `/estates pos1`, `pos2`, `create <name> <rent|buy> <price> [period] [max-ahead] [full-height]`, `delete`, `setprice`, `reset`, `reload`.
- **Set-up bar (1.24.0):** `/estates createbar` swaps the admin's hotbar for the plot tools: corner 1 and 2 (markers only you see), price (dialog), sign point (an existing sign or a free spot that gets a sign), rent or buy (sneak: rent period and how far ahead tenants may pay), settings (all at once, or the settings menu of a clicked plot), undo, create and leave. The inventory is stored and comes back on leave, quit, death, reload and restart.
- **Admin menu (1.24.0):** `/estates admin` lists every plot; its settings menu changes price, rent or buy, rent terms, owner, members, auto-renew, greeting and resale offer, and can show, teleport or delete.
- **Automatic grid (1.24.0):** select an area (set-up bar corners or pos1/pos2) and run `/estates auto SIZE [ROAD] [ROAD-BLOCK] [BORDER-BLOCK]` for plots like PlotSquared with roads between. Particle preview first, then `/estates auto apply`; `/estates auto undo` restores every block and deletes the plots nobody owns yet.
- **Plot detection (1.24.0):** `/estates detect` reads the loaded world around you (or the selection) and proposes plots around existing buildings and on flat, dry ground near roads. Accept or skip each proposal in the menu (`/estates detect list`), or accept all.
- Texts in seven languages (`lang/en.yml`, `de`, `fr`, `it`, `pt_br`, `ru` and `zh_cn`) through the Vystorm Core language system (player language, `/vadmin language audit`); `config.yml` is editable in game with `/vadmin config`.
- Full mode needs [Vystorm Core](https://www.spigotmc.org/resources/139848/) 0.65.0 or newer (free); Vault optional. What the build checks: Java 21 bytecode (`--release 21`), compiled against the Paper API 1.21.11 and, in `compat1206` and `test1206`, against Paper 1.20.6. Use the Java version your server needs.
- Tested on Paper and Purpur 26.2, Paper 1.20.6 and Spigot 26.2.

On servers without Paper Dialogs, confirmations and member/resale text prompts use Core's chat fallback. Plot and market chest menus, protection and transactions remain available. Snapshot restoration skips block types or states that the running server does not recognize. On dialog-capable servers, native dialogs remain unchanged; Core selects the implementation by available API classes.

## Lite mode

When Core is missing, disabled or older than 0.65.0, admins can offer a free, full-height chunk by writing `[estate]`, a new plot name and `rent` or `buy` on the first three lines of a sign. Right-click the sign to take the plot. For rentals each click adds seven days, up to 30 days ahead. Lite uses the same plot file as full mode and honors existing sign links and plot boundaries. To replace a sign, write `[estate]` and the existing plot name, leaving the third line blank. Paid offers, resales, auto-renewals and auctions wait for Core.

Lite limits who can place, break or right-click blocks on a plot. The additional protections listed above, including explosions, fluids and pistons, require full mode. The console and joining operators receive the Core download link.

## Plot alerts (1.14.0)

`/estates alerts watch [plot]` and `/estates alerts price <amount>`: get told (or find it in your inbox) when a watched plot or any plot within your price becomes free or goes up for sale.

## Plot market

One menu for everything on offer. Open it with `/estates market`, the button in `/estates`, the Vystorm Core main menu (Economy → Rent/buy plots) or the **[Show offer]** button in chat when you walk into a free plot.

- **Tabs and filters:** all offers / for rent / for sale / from players, world, price range (presets set in the config), size (small, medium, large by ground area). Left-click a filter for the next option, right-click to go back.
- **Sorting:** cheapest, largest, nearest, newest or shortest rent period first. Pages when there are more plots than fit.
- **Every plot at a glance:** name and type, price (rent with period and how far ahead you can pay; player offers with seller, paid rent time and the server tax), size (width × length, area, full height or not), world and coordinates with distance and direction from you, members, and whether the plot is rebuilt to its original look when it becomes free.
- **Detail page:** rent or buy straight from the menu with a confirmation that shows price and period. It is the same purchase as at the sign: same limits (`vystormestates.limit.<n>`), same Vault payment, same resale hand-over. Also: show the border with particles (only you see them) and teleport in front of the sign (`vystormestates.teleport`).
- Respects everything else: without an economy plugin only free plots can be taken, plots in unloaded worlds are hidden, your own offers cannot be bought by yourself, and players without `vystormestates.use` can look but not buy.

## Area flags

With Vystorm Core 0.74.0 or newer and Vystorm Protect, admins can set these player flags per area under **Plugins** in Protect's menu.

- `plot-create` controls whether an admin standing in the area can run `/estates create`.
- `plot-enter-messages` controls plot entry notices, including owner greetings, prices and the market offer button.

## Permissions

| | |
|---|---|
| `vystormestates.use` | rent, buy, manage own plots, leave memberships (`resign`), manage temporary guests, plot menu (everyone) |
| `vystormestates.resell` | offer own plots to other players (everyone) |
| `vystormestates.teleport` | teleport from `/estates market` and the plot menu (everyone) |
| `vystormestates.limit.<n>` | plots per player |
| `vystormestates.admin` | create plots, link signs (op) |
| `vystormestates.bypass` | build everywhere, manage all plots (op) |

## Switches

Every feature has an on/off switch in `config.yml` (all on by default, listed in Vystorm Core's `/vadmin features`, applied on reload): `plots.enabled` (the whole plugin), `signs.enabled`, `protection.enabled`, `protection.unowned-plots`, `protection.explosions`, `protection.fluids-and-pistons`, `members.enabled`, `guests.enabled`, `roles.enabled`, `leave.enabled`, `auto-renew.enabled`, `rent-warnings.enabled`, `plot-limit.enabled`, `transfer.enabled`, `border.enabled`, `info.enabled`, `enter-messages`, `greetings.enabled`, `plot-menu`, `resale.enabled`, `resale.rented-plots`, `market.enabled`, `market.show-distance`, `market.enter-button`, `teleport.enabled`, `auctions.enabled`, `auctions.announce`, `alerts.enabled`, `snapshots.enabled`, `snapshots.restore-when-freed`, `inactive-owners.enabled`, `regions.enabled`, `rankings.enabled` (the rankings below), `setup-bar.enabled`, `hub.enabled`, `admin-menu.enabled`, `auto-grid.enabled`, `auto-detect.enabled`, `edges.enabled`, `holograms.enabled`, `tutorial.enabled`. A switched-off feature answers "This feature is switched off on this server."; plots, members, guests, roles, offers, auctions and snapshots stay saved. Payments have no switch of their own: plots with price 0 need no economy.

## Placeholders

With Vystorm Core 0.65.0 the plugin registers the namespace `estates` (server thread; empty while `plots.enabled` is off): `plots_owned`, `plots_limit`, `plot`, `plot_owner`, `plot_mode`, `plot_price`, `plot_until`, `plot_remaining`, `plot_members`, `plot_is_owner`, `plots_total`, `plots_free`. Examples: `%vystorm_estates_plot_owner%` (owner of the plot the player stands in) and `{estates:plots_owned}`. `/vadmin placeholders estates` lists them.

## Rankings (1.20.0)

With Vystorm Core 0.67.0 or newer the plugin offers two rankings (offline players included, no plot names or positions):

| Source id | Counts |
| --- | --- |
| `estates:plots` | Plots a player owns, bought or rented |
| `estates:area` | Ground area of all plots a player owns, in blocks (width times length) |

Vystorm Boards 1.21.0 or newer shows them on a board; put a text element above as heading:

```yaml
elements:
  - {type: text, text: "<gold>Biggest landowners", x: 16, y: 12, size: 22}
  - {type: top, source: "estates:area", x: 16, y: 48, width: 480, rows: 10, highlight: true}
```

Placeholders, with `<key>` = `plots` or `area` and `<n>` = 1 to 100: `%vystorm_estates_top_<key>_<n>_name%`, `%vystorm_estates_top_<key>_<n>_value%` (formatted in the viewer's language; `_raw` for the plain number), `%vystorm_estates_rank_<key>%` and `%vystorm_estates_value_<key>%` for the viewer (`-` if none). Short form in Vystorm texts: `{estates:top_plots:1:name}`, `{estates:rank_area}`. `/vadmin placeholders rankings` lists them. Switch: `rankings.enabled`. With an older Core the plugin offers no rankings and works as before.

## Config

| Key | Default | |
|---|---|---|
| `guests.max-duration` | `7d` | longest temporary grant; existing deadlines stay unchanged on reload |
| `guests.max-per-plot` | `10` | active guests per plot; 0 prevents new guests, existing guests can still be renewed |
| `plot-menu` | `true` | `/estates menu`, plain `/estates` and the Core main menu entry |
| `resale.enabled` | `true` | players may sell plots to each other (needs Vault) |
| `resale.rented-plots` | `true` | rented plots can be passed on with their remaining paid time; switching it off suspends open rental offers until enabled again |
| `resale.tax` | `0.0` | share of the price the server keeps (0.1 = 10 %) |
| `resale.max-price` | `0` | highest price a player may ask, 0 = no limit |
| `market.sort` | `price` | sort order when the market opens: `price`, `size`, `distance`, `newest`, `period` |
| `market.page-size` | `45` | plots per page (9 to 45) |
| `market.show-distance` | `true` | distance and direction line on every plot |
| `market.price-steps` | `[100, 1000, 10000]` | limits of the price filter presets |
| `market.size-small` / `market.size-large` | `256` / `1024` | ground area (m²) up to which a plot is small / from which it is large |
| `market.enter-button` | `true` | chat button to the offer when walking into a free plot or a player offer |

## Building

`./gradlew build` → `build/libs/VystormEstates-<version>.jar`

Build with JDK 25; all Java sources target release 21. Compile against Core 0.74.0 or newer with `-PvystormCoreJar=<path-to-core.jar>` (default: `libs/Vystorm_Core.jar`). `check` includes `compat1206`, compiling all main sources against local Paper 1.20.6 jars, and `test1206`, running compatibility tests against those libraries. Set `-Ppaper1206Libraries=<libraries-directory>` if they are not at `<home>/source/tools/smoke-1206/libraries`. These checks work offline with cached Gradle dependencies. Modern Paper adapters are supplied by Core's compatibility module; Estates needs no separate adapter source set.

## Plot bounds and damaged data

`/estates info [plot]` also shows the world and both inclusive XYZ corners. The existing information permissions apply.

Invalid plot records are logged, remain inactive, and are preserved during saves of other plots; their names cannot be reused until repaired while the server is stopped. If the entire `plots` value is malformed, plot changes are suspended until the repaired file is reloaded and the file is left unchanged. This preserves repairable data; it does not restore protection for an invalid plot.


## Free feature update 1.11.0

Add independent plot roles through `/estates role <player> <visitor|container|build> <on|off> [plot]`, `/estates roles [plot]` and the plot menu's access-role editor. Only the current owner or a player with the existing bypass permission can manage roles; role holders never gain plot management rights.

Visitor access permits doors, gates, buttons and pressure plates. Container access permits opening and using containers, including inventory holders on entities. Build access permits block and decoration changes; breaking a container also requires container access, so a builder cannot bypass the separate storage right by collecting its drops. Visitor interaction does not grant use of the held tool/item. Role changes immediately affect already-open container clicks and drags.

Owners, existing permanent members and unexpired temporary builders retain their previous full access. Roles apply only to non-members without temporary builder status and are independent grants, not deny overrides. There are at most 50 role holders per plot. Existing public walking/entry behavior is unchanged. Role records are saved in the existing `estates.yml`; security changes wait for older queued snapshots and are written before confirmation, with rollback on write failure. Transfer, sale, expiry and owner removal clear the grants. No new economy or ownership system is introduced.

## License

Copyright (c) 2026 Esoren / Vystorm

Versions after 1.17.0 are licensed under the GNU General Public License v3.0 (GPL-3.0), see [LICENSE](LICENSE).
Version 1.17.0 and earlier were released under the MIT License ([LICENSE-MIT-until-1.17.0.txt](LICENSE-MIT-until-1.17.0.txt)) and stay available under those terms.
