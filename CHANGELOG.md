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

