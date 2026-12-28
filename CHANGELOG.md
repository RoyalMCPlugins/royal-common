## 2026.53.0 - 2026-12-28

For plugin developers: this is the shared library inside the Royal plugins. Servers don't install it.

### Fixes
- `ProfileScope` is more careful when it gives a player's old data to a profile. Coming from 2026.52.3, no code changes are needed: build your plugin against this version. Coming from an older one? Read the 2026.52.3 notes first.

## 2026.52.3 - 2026-12-27

For plugin developers: this is the shared library inside the Royal plugins. Servers don't install it.

### Features
- `RoyalItemsCheck.icon(stack)` gives a copy of an item with the name and lore RoyalItems shows on it, for menus that add lines of their own. Only put it in a menu, never hand it to a player. Without RoyalItems it is a plain copy.

### Changes
- **`RoyalItemsCheck.isPlain` is true for an untouched vanilla item only**, apart from data in namespaces you ignore. RoyalItems 2026.52.4 doesn't write on items any more, so items with a name and lore from an older RoyalItems no longer count as plain. Tell server owners to update RoyalItems together with your plugin.
- `RoyalItemsCheck.dress` is gone. A new `ItemStack` is already what players hold.

## 2026.52.2 - 2026-12-26

For plugin developers: this is the shared library inside the Royal plugins. Servers don't install it.

### Features
- `ProfileScope`, in the new package `com.mystipixel.royalcommon.profile`, keeps a plugin's data per RoyalSkyblock profile, and per player on servers without RoyalSkyblock. The plugin brings its own tables through `ProfileRows` and hears about changes through `ProfileListener`.
- It moves a player's old data to their first profile once, moves data along when a coop member leaves, and keeps everything closed when RoyalSkyblock was there before and is missing at a start.
- `RoyalSkyblockHook` finds the server's RoyalSkyblock for `ProfileScope`, without a dependency on it. It needs RoyalSkyblock 2026.52.2 or newer.
- `EconGuardReporter` can name the profile on both sides of a report. An EconGuard without that support gets the report without profiles.
- `PretendSkyblock` stands in for RoyalSkyblock in unit tests. It is in the new `tests` jar of the same version.

The README has the details under "Data per profile". Nothing changes for a plugin that doesn't use the new classes.

## 2026.52.1 - 2026-12-25

For plugin developers: this is the shared library inside the Royal plugins. Servers don't install it.

### Features
- `Colors.legacy` turns `&` codes and `&#RRGGBB` colours into a legacy string for chat and menu titles.
- `MissingKeys.leaveOut` names settings that are never added to an existing file. Use it for a setting whose shipped value is not what the plugin does without it.
- `MissingKeys.applyAndLog` adds the missing settings, logs the result and never throws.
- `DatabaseSettings.oldMysqlProperties` names the `mysql.properties` line your plugin used to ship. A config that still has exactly that line uses the current default, in memory only.
- `Database.lockWaitSql` gives the row lock limit to plugins that open their own MySQL pool.

### Fixes
- The default MySQL properties now include `allowPublicKeyRetrieval=true`, so a login on a new MySQL 8 server works without extra settings.
- `RoyalItemsCheck.isPlain` asks RoyalItems itself. Items it dressed still count as plain after its config changed or while it is switched off. This needs RoyalItems 2026.52.0 or newer.

## 2026.52.0 - 2026-12-24

For plugin developers: this is the shared library inside the Royal plugins. Servers don't install it.

### Features
- Safe config loading (`ConfigFile`, `DataFile`): a file with a YAML error is never replaced, a reload keeps the last good copy, and the error names the file and line.
- `MissingKeys` adds new settings to an existing file with their comments, after a backup. Your own lines are not touched.
- `StrictValues` reads costs and durations and reports a mistyped one instead of treating it as free.
- One database opener for SQLite, MySQL and MariaDB (`Database`), with a lock timeout on MySQL.
- `MainQueue`, a hand-back to the main thread that loses nothing at shutdown and keeps working through an eco reload.
- Shared hooks for Vault, RoyalSkyblock, RoyalMayors, EconGuard and RoyalItems, all optional at runtime.
- `StartupLock`, `ClickGuard`, `UntradeableKeys`, `DuplicateServerCheck`, `SqlFailures`, `Players` and `Startup`.

### Fixes
- A server that restarts after a crash no longer keeps claiming the players it had.
- A key that failed to reload is reported again on the next poll, and one failing lookup no longer stops polling.
- Leases are renewed without a placeholder insert and stay released after a stop.

## 2026.42.1 - 2026-10-15

_Maintenance release._

## 2026.42.0 - 2026-10-13

### Fixes
- forget keys that stop being watched while a poll runs (`b60bd7d`)

## 2026.41.1 - 2026-10-11

_Maintenance release._

## 2026.41.0 - 2026-10-11

### Features
- add the shared database pieces for network-safe storage (`00a3985`)

