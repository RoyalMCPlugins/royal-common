package com.mystipixel.royalcommon.profile;

import com.mystipixel.royalcommon.config.BadYamlException;
import com.mystipixel.royalcommon.config.DataFile;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Coop moves that still have to be done, on disk because RoyalSkyblock announces each of them only once.
 * Thread-safe.
 */
final class ProfileMoves {

    static final String FILE_NAME = "profile-moves.yml";

    /** @param to null when the rows are to be deleted */
    record Note(UUID id, ProfileKey from, ProfileKey to, ProfileRows.Why why) {

        boolean touches(ProfileKey key) {
            return from.equals(key) || key.equals(to);
        }
    }

    private final DataFile file;
    private final List<Note> notes = new ArrayList<>();
    private volatile boolean empty = true;
    // keys whose rows are still to be taken away
    private volatile Set<ProfileKey> leaving = Set.of();

    ProfileMoves(File dataFolder) {
        this.file = DataFile.of(dataFolder, FILE_NAME);
    }

    synchronized void load() throws IOException {
        try {
            for (Map<?, ?> map : file.load().getMapList("moves")) {
                Object to = map.get("to-player");
                notes.add(new Note(UUID.fromString(text(map, "id")),
                        new ProfileKey(UUID.fromString(text(map, "from-player")), text(map, "from-profile")),
                        to == null ? null : new ProfileKey(UUID.fromString(to.toString()), text(map, "to-profile")),
                        to == null ? null : ProfileRows.Why.valueOf(text(map, "why"))));
            }
            changed();
        } catch (BadYamlException e) {
            throw new IOException(e.getMessage() + ". The previous copy is " + file.backup().getName(), e);
        } catch (IllegalArgumentException edited) {
            throw new IOException(FILE_NAME + ": an entry is not readable (" + edited.getMessage() + "). Fix or remove it;"
                    + " the previous copy is " + file.backup().getName(), edited);
        }
    }

    private static String text(Map<?, ?> map, String key) {
        Object value = map.get(key);
        if (value == null) {
            throw new IllegalArgumentException("no " + key);
        }
        return value.toString();
    }

    /** Without a lock: asked at every use of a player's data. */
    boolean isEmpty() {
        return empty;
    }

    /** Whether the rows under this key are still to be moved away or deleted. */
    boolean leaving(ProfileKey key) {
        return leaving.contains(key);
    }

    /** Whether the rows under this key are to be deleted. */
    synchronized boolean deleting(ProfileKey key) {
        return notes.stream().anyMatch(note -> note.to() == null && note.from().equals(key));
    }

    /** Whether a move noted earlier has to come first, because it is about the same data. */
    synchronized boolean blocked(Note note) {
        for (Note earlier : notes) {
            if (earlier.equals(note)) {
                return false;
            }
            if (earlier.touches(note.from()) || note.to() != null && earlier.touches(note.to())) {
                return true;
            }
        }
        return false;
    }

    private void changed() {
        empty = notes.isEmpty();
        Set<ProfileKey> keys = new HashSet<>();
        for (Note note : notes) {
            keys.add(note.from());
        }
        leaving = Set.copyOf(keys);
    }

    synchronized List<Note> all() {
        return List.copyOf(notes);
    }

    /** Remembers the move, also when writing it to disk fails; it can still be done while the server runs. */
    synchronized void add(Note note) throws IOException {
        notes.add(note);
        changed();
        save();
    }

    synchronized void done(Note note) throws IOException {
        if (notes.remove(note)) {
            changed();
            save();
        }
    }

    private void save() throws IOException {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Note note : notes) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("id", note.id().toString());
            map.put("from-player", note.from().player().toString());
            map.put("from-profile", note.from().scope());
            if (note.to() != null) {
                map.put("to-player", note.to().player().toString());
                map.put("to-profile", note.to().scope());
                map.put("why", note.why().name());
            }
            list.add(map);
        }
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().setHeader(List.of("Data that changes hands because somebody left a coop or a profile was deleted.",
                "Entries go away by themselves once that is done; don't edit this while the server runs."));
        yaml.set("moves", list);
        file.save(yaml);
    }
}
