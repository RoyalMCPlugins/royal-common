package com.mystipixel.royalcommon.profile;

import com.mystipixel.royalcommon.config.BadYamlException;
import com.mystipixel.royalcommon.config.DataFile;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * What this server remembers about RoyalSkyblock between starts. One file per plugin and server, never in the
 * database: servers with and without RoyalSkyblock may share that.
 *
 * <p>Two steps. {@code seen}: RoyalSkyblock has run here. {@code used}: a player has been given a profile's data.
 * Only the second counts when RoyalSkyblock is gone, so an owner who merely tried it is not locked out.
 *
 * <p>The staff's word that RoyalSkyblock was removed for good is one file for all Royal plugins of the server.
 */
final class ProfileMemory {

    static final String FILE_NAME = "royalskyblock-seen.yml";
    static final String REMOVED_FILE_NAME = "RoyalSkyblock-removed.txt";
    private static final long RETRY_MILLIS = 10_000;

    private final DataFile file;
    private final File removedFile;
    private final File skyblockFolder;
    private final Logger logger;
    private volatile boolean seen;
    private volatile boolean used;
    private volatile boolean unreadable;
    private long failedAt;
    private boolean failed;

    ProfileMemory(File dataFolder, boolean usedBefore, Logger logger) {
        this.file = DataFile.of(dataFolder, FILE_NAME);
        File plugins = dataFolder.getAbsoluteFile().getParentFile();
        this.removedFile = new File(plugins, REMOVED_FILE_NAME);
        this.skyblockFolder = new File(plugins, "RoyalSkyblock");
        this.logger = logger;
        try {
            YamlConfiguration yaml = file.load();
            this.seen = yaml.contains("seen");
            this.used = usedBefore || yaml.getBoolean("used");
        } catch (BadYamlException e) {
            // it was there, so RoyalSkyblock was too; rather closed once too often than open
            unreadable = true;
            used = true;
            logger.warning(e.getMessage() + ". Treating this server as one that uses RoyalSkyblock.");
        }
    }

    /** Whether a player on this server has been given a profile's data before. */
    boolean used() {
        return used;
    }

    boolean skyblockFolderExists() {
        return skyblockFolder.isDirectory();
    }

    /** RoyalSkyblock runs. False when that can't be written down: nothing of value may be opened then. */
    boolean markSeen() {
        return seen && !unreadable || write(used);
    }

    /** A profile's data is about to be given to a player. False when that can't be written down. */
    boolean markUsed() {
        return used && seen && !unreadable || write(true);
    }

    private synchronized boolean write(boolean nowUsed) {
        if (seen && !unreadable && (used || !nowUsed)) {
            return true;
        }
        if (failed && System.currentTimeMillis() - failedAt < RETRY_MILLIS) {
            return false;
        }
        try {
            if (unreadable) {
                Files.move(file.file().toPath(), new File(file.file().getPath() + ".broken").toPath(),
                        StandardCopyOption.REPLACE_EXISTING);
            }
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.options().setHeader(List.of("RoyalSkyblock has run on this server. If it is ever missing at a start,",
                    "players' things stay closed instead of being mixed up between profiles.",
                    "Don't delete this file. Copying the plugin folder to another server? Leave it out there."));
            yaml.set("seen", Instant.now().toString());
            yaml.set("used", nowUsed);
            file.save(yaml);
            seen = true;
            used = nowUsed;
            unreadable = false;
            failed = false;
            return true;
        } catch (IOException e) {
            failed = true;
            failedAt = System.currentTimeMillis();
            logger.log(Level.SEVERE, "Could not write " + file.file() + ". Players' things stay closed until that"
                    + " works: check the folder's permissions and the free disk space.", e);
            return false;
        }
    }

    boolean removalConfirmed() {
        return removedFile.isFile();
    }

    void confirmRemoval(String by) throws IOException {
        Files.writeString(removedFile.toPath(), "RoyalSkyblock was removed from this server for good, confirmed by " + by
                + " on " + Instant.now() + ".\nThe Royal plugins keep one set of data per player while this file"
                + " exists. It is deleted when RoyalSkyblock runs again.\nCopying the plugins folder to another server?"
                + " Leave this file out there.\n");
    }

    /** RoyalSkyblock runs again, so what staff confirmed no longer holds. */
    void endRemoval() {
        try {
            if (Files.deleteIfExists(removedFile.toPath())) {
                logger.info("RoyalSkyblock is back, so " + REMOVED_FILE_NAME + " was deleted.");
            }
        } catch (IOException e) {
            logger.log(Level.SEVERE, "Could not delete " + removedFile + ". Delete it by hand: with it, a start without"
                    + " RoyalSkyblock would open players' things without their profiles.", e);
        }
    }
}
