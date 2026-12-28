# royal-common

Shared code for the Royal plugins: pieces that several plugins would otherwise each write and fix on their own.

It is a library, not a plugin. Do not put it in a server's `plugins` folder. Each plugin shades it into its own jar and relocates it, so two plugins built against different versions never clash.

## Using it in a plugin

Add the repository and the dependency. Use a release version (for example `2026.42.0`, see the releases page) as the version. The repository is the `maven` branch of this repo, so no account or token is needed.

```xml
<repositories>
    <repository>
        <id>royal-common</id>
        <url>https://raw.githubusercontent.com/RoyalMCPlugins/royal-common/maven</url>
    </repository>
</repositories>

<dependency>
    <groupId>com.github.joogiebear</groupId>
    <artifactId>royal-common</artifactId>
    <version>VERSION</version>
</dependency>
```

Shade and relocate it. Replace `royalbank` with the plugin's own package name.

```xml
<plugin>
    <groupId>org.apache.maven.plugins</groupId>
    <artifactId>maven-shade-plugin</artifactId>
    <version>3.6.2</version>
    <executions>
        <execution>
            <phase>package</phase>
            <goals>
                <goal>shade</goal>
            </goals>
            <configuration>
                <createDependencyReducedPom>false</createDependencyReducedPom>
                <relocations>
                    <relocation>
                        <pattern>com.mystipixel.royalcommon</pattern>
                        <shadedPattern>com.mystipixel.royalbank.libs.royalcommon</shadedPattern>
                    </relocation>
                </relocations>
            </configuration>
        </execution>
    </executions>
</plugin>
```

The library only needs the JDK and the Bukkit API at runtime. JDBC drivers, the connection pool and Vault stay the plugin's own (Paper's library loader in the plugins today); the classes that need them are only loaded when a plugin calls them.

## What's in it

The full API with examples is in each class's Javadoc. In short:

`com.mystipixel.royalcommon.config`: reading YAML without surprises.

- `ConfigFile`: one editable file backed by the jar's copy. A broken file is an error at startup and is ignored on reload (the last good copy stays in use); the admin's file is never written.
- `MissingKeys`: adds settings a newer jar ships to the admin's file, with their comments and a backup. No existing line changes.
- `DataFile`: a file the plugin writes itself; atomic saves, and a corrupt file is never replaced.
- `StrictValues`, `ConfigProblems`, `Durations`: costs, durations and counts where a typo is reported instead of becoming zero.
- `Yaml`, `BadYamlException`: strict parsing with a one-line `file line N: problem` message.

`com.mystipixel.royalcommon.storage`: databases, also for several servers sharing one MySQL.

- `Database`, `DatabaseSettings`: opens the pool from a `storage:` section with the same SQLite and MySQL settings in every plugin. Needs HikariCP and the JDBC driver in the plugin's `libraries:`.
- `TxRunner`, `Tx`, `Dialect`: one transaction per unit of work, row locks in a stable order, retry on deadlock or busy database.
- `DbExecutor`, `MainThread`, `MainQueue`: the plugin's single ordered database thread and the hand-back to the main thread. Use `MainQueue` for anything that moves money or items: results still reach the player during a shutdown, and anything that cannot is logged.
- `BusyGuard`: one in-flight action per player.
- `VersionPoller`: notices rows another server changed.
- `PlayerHandoff`: waits for the previous server's quit save before loading a player. A crashed server's players free up by themselves; `releaseLeftovers()` at enable makes that quicker.
- `Lease`: one server at a time runs a network-wide job.
- `SchemaVersion`: migrations that are safe when servers start together.
- `ServerId`: the id each server uses in leases and hand-off rows.
- `DuplicateServerCheck`: warns when two running servers use the same id, as after copying a server folder.
- `SqlFailures`: tells a database outage from a bad row.

`com.mystipixel.royalcommon.profile`: one set of data per RoyalSkyblock profile, and per player where there is no RoyalSkyblock. See [Data per profile](#data-per-profile).

- `ProfileScope`: whose data a player uses right now, and the moves that go with profiles and coops.
- `ProfileRows`, `ProfileListener`: what the plugin supplies: its tables, and what it wants to hear.
- `Skyblock`: RoyalSkyblock's answers: gamemode, blocked features, names of profiles, notes.

`com.mystipixel.royalcommon.hooks`: other plugins, reached without a build-time dependency. Each does nothing when the other plugin is missing.

- `VaultEconomy`: the current Vault economy, looked up on every call.
- `SkyblockSave`: asks RoyalSkyblock to save a profile right after items or coins moved.
- `MayorsModifiers`: RoyalMayors perk multipliers.
- `EconGuardReporter`: reports to EconGuard and asks it about players. Reports can name the profile on both sides.
- `RoyalSkyblockHook`: the server's RoyalSkyblock, for `ProfileScope`.
- `RoyalItemsCheck`: whether a stack is the plain vanilla item, dressed by RoyalItems or not. `icon` gives a menu the item as players see it.

`com.mystipixel.royalcommon.menu`, `text` and `util`:

- `Colors`: turns `&` codes and `&#RRGGBB` colours into a legacy string for chat, menu titles and signs.
- `ClickGuard`: ignores cancelled clicks, double-clicks and clicks that follow too fast.
- `Players.isLive`: whether a player object is still safe to give items to after async work.
- `Startup.fail`: disables a plugin cleanly when it cannot load its config or database.
- `StartupLock`: for a plugin that protects something, which stays on and denies everything instead.

`com.mystipixel.royalcommon.items`:

- `UntradeableKeys`: data tags that mark an item as never tradeable, sellable or storable, also inside bundles and shulker boxes.

## Data per profile

On a RoyalSkyblock server every profile has its own things. On any other server a player has one set. `ProfileScope` tells a plugin which of the two it is, so the plugin only stores a player and a word: the profile's id, or its own word for "no profiles".

```java
scope = ProfileScope.builder(this)
        .perPlayerWord("global")                              // what the rows hold today; may be null
        .rows(new SackRows(), database, db, "royalsacks", serverId)
        .listener(new SackProfiles())
        .build();
scope.start();                                                // onEnable, after the plugin's own tables exist
// onDisable: scope.stop(), then shut the database thread down
```

Put `RoyalSkyblock` in `softdepend`. Create the scope once per start and keep it over config reloads. The database thread should hand its results to a `MainQueue`.

**Ask every time.** `scope.now(player)` has three answers:

| Answer | When | What to do |
|---|---|---|
| `PER_PLAYER` | no RoyalSkyblock | use the key; everything as it always was |
| `PER_PROFILE` | RoyalSkyblock runs | use the key of the active profile |
| `NOT_NOW` | the profile is loading, something is being moved, or RoyalSkyblock is off, too old or missing | start nothing. `reason().passing()` tells "wait a moment" from "closed, staff have to act". Never use the per-player data instead |

**Keep the key.** Take it when something starts. When the database answers, `scope.isCurrent(key)` says whether the player is still there. If not, the result goes back to where it came from: `scope.whereNow(key)`. Give items or coins only while the key is current; otherwise store them as owed under the key and pay when `loaded(key)` comes. What is still unsaved in memory is always written under the key it was read with, also when the answer is `NOT_NOW`.

**`ProfileRows`** is the plugin's own SQL: move rows from one key to another, delete them, and a few questions. With it the helper does the rest:

- When RoyalSkyblock is added, each player's old data goes to their oldest own profile that is not Ironman, once, after a copy of the tables was made. This happens by itself only when nobody can have mixed things up before. Otherwise staff do it: `oldData(limit)` lists the players, `moveOldData(player)` moves one.
- When a member leaves a coop, their data follows them, goes to whoever claims it, or is deleted, as RoyalSkyblock says. Each move is on disk before the event is over and is done exactly once.
- When RoyalSkyblock was here and is missing at a start, everything stays closed. `confirmRemoval(name)` is for a staff command: from the next start on the server is per player, for all Royal plugins. `handBack(player, profile)` then gives a player one profile's data; it always needs that confirmation.

`ProfileRows.move` runs in a transaction that may be repeated. Rows that are there already stay, and amounts are added up. Several servers may share the database, so save changes or check a version, never a whole copy.

**`ProfileListener`**: `loaded(key, join)` means read it now, `forget(key)` means queue what is unsaved and drop the copy, `beforeSwitch(event)` can refuse a switch while something is being paid. A plugin without `rows` gets `changedHands` instead and does the moves itself.

**Files and tables.** `royalskyblock-seen.yml` and `profile-moves.yml` in the plugin's folder, `RoyalSkyblock-removed.txt` in `plugins` once staff confirmed a removal, and three tables `<prefix>_profile_...`. A server without RoyalSkyblock only gets the tables. On MySQL, old data moves by itself no sooner than five minutes after the first start with this, so other servers on the database can be noticed. Start servers without RoyalSkyblock first if they share it.

**Unit tests.** `PretendSkyblock` stands in for RoyalSkyblock without a server. It is in the `tests` jar of the same version:

```xml
<dependency>
    <groupId>com.github.joogiebear</groupId>
    <artifactId>royal-common</artifactId>
    <version>VERSION</version>
    <classifier>tests</classifier>
    <scope>test</scope>
</dependency>
```

```java
PretendSkyblock skyblock = new PretendSkyblock();             // or new PretendSkyblock(State.ABSENT)
ProfileScope scope = ProfileScope.builder(folder, logger).skyblock(skyblock).perPlayerWord("global").build();
scope.start();
UUID solo = skyblock.create(player, "solo");
skyblock.join(player, solo);
```

Test each plugin both ways: with `RUNNING` and with `ABSENT`.

## Building

Needs JDK 25 (paper-api 26.2 is compiled for it). The output targets Java 21.

```sh
mvn -B verify
```

To run the two-server tests as CI does, point them at a MySQL or MariaDB database:

```sh
ROYALCOMMON_TEST_MYSQL_URL='jdbc:mysql://127.0.0.1:3306/royaltest' mvn -B verify
```

## Dev builds

Every push to the `dev` branch publishes a numbered build (`YEAR.WEEK.0-dev.N`) to the `maven-dev` branch, for the plugins' own `dev` branches:

```xml
<repository>
    <id>royal-common-dev</id>
    <url>https://raw.githubusercontent.com/RoyalMCPlugins/royal-common/maven-dev</url>
</repository>
```

A dev build is not a release. Never release a plugin that depends on one.

## Releases

Run the Release workflow from GitHub Actions. It tags `YEAR.WEEK.PATCH`, writes `CHANGELOG.md`, publishes the jar to the `maven` branch and creates a GitHub release.
