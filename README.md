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

`com.mystipixel.royalcommon.hooks`: other plugins, reached without a build-time dependency. Each does nothing when the other plugin is missing.

- `VaultEconomy`: the current Vault economy, looked up on every call.
- `SkyblockSave`: asks RoyalSkyblock to save a profile right after items or coins moved.
- `MayorsModifiers`: RoyalMayors perk multipliers.
- `EconGuardReporter`: reports to EconGuard and asks it about players.
- `RoyalItemsCheck`: whether a stack is the plain vanilla item, dressed by RoyalItems or not.

`com.mystipixel.royalcommon.menu`, `text` and `util`:

- `Colors`: turns `&` codes and `&#RRGGBB` colours into a legacy string for chat, menu titles and signs.
- `ClickGuard`: ignores cancelled clicks, double-clicks and clicks that follow too fast.
- `Players.isLive`: whether a player object is still safe to give items to after async work.
- `Startup.fail`: disables a plugin cleanly when it cannot load its config or database.
- `StartupLock`: for a plugin that protects something, which stays on and denies everything instead.

`com.mystipixel.royalcommon.items`:

- `UntradeableKeys`: data tags that mark an item as never tradeable, sellable or storable, also inside bundles and shulker boxes.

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
