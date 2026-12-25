package com.mystipixel.royalcommon.profile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.mystipixel.royalcommon.profile.testing.PretendSkyblock;
import com.mystipixel.royalcommon.storage.TestDb;
import java.time.Duration;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "ROYALCOMMON_TEST_MYSQL_URL", matches = ".+")
class MySqlProfileScopeTest extends ProfileScopeTest {

    @Override
    DataSource open() {
        return TestDb.mysql(System.getenv("ROYALCOMMON_TEST_MYSQL_URL"), System.getenv("ROYALCOMMON_TEST_MYSQL_USER"),
                System.getenv("ROYALCOMMON_TEST_MYSQL_PASSWORD"), 4);
    }

    @Test
    void oldDataWaitsForOtherServersToStartAfterTheUpdate() throws Exception {
        put(ann, WORD, 5);
        PretendSkyblock skyblock = new PretendSkyblock();
        Server server = new Server("sky", skyblock);
        server.firstWait = Duration.ofMinutes(5);
        server.start();
        UUID solo = skyblock.create(ann, "solo");
        UUID other = skyblock.create(bob, "solo");
        server.join(ann, solo);
        server.join(bob, other);
        assertClosed(ProfileAnswer.Reason.OLD_DATA_MOVING, server.now(ann));
        assertProfile(bob, other, server.now(bob));
        new Server("survival", new PretendSkyblock(Skyblock.State.ABSENT)).start();
        skyblock.quit(ann);
        server.join(ann, solo);
        assertProfile(ann, solo, server.now(ann));
        assertEquals(5, amount(ann, WORD));
        assertFalse(logged("SEVERE"));
    }

    @Test
    void whatPlayersStoreWhileItWaitsDoesNotLeaveOldDataToStaff() throws Exception {
        put(ann, WORD, 5);
        PretendSkyblock skyblock = new PretendSkyblock();
        Server server = new Server("sky", skyblock);
        server.firstWait = Duration.ofMinutes(5);
        server.start();
        UUID solo = skyblock.create(ann, "solo");
        server.join(ann, solo);
        put(bob, UUID.randomUUID(), 1);
        TestDb.exec(tx, "UPDATE test_profile_state SET changed_at = 0 WHERE name = 'created'");
        skyblock.quit(ann);
        server.join(ann, solo);
        assertEquals(5, amount(ann, solo));
    }

    @Override
    void assertBackup(long total) throws Exception {
        assertEquals(total, TestDb.queryLong(tx, "SELECT SUM(qty) FROM amounts_before_profiles"));
    }
}
