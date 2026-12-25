package com.mystipixel.royalcommon.profile;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.mystipixel.royalcommon.storage.TestDb;
import javax.sql.DataSource;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "ROYALCOMMON_TEST_MYSQL_URL", matches = ".+")
class MySqlProfileScopeTest extends ProfileScopeTest {

    @Override
    DataSource open() {
        return TestDb.mysql(System.getenv("ROYALCOMMON_TEST_MYSQL_URL"), System.getenv("ROYALCOMMON_TEST_MYSQL_USER"),
                System.getenv("ROYALCOMMON_TEST_MYSQL_PASSWORD"), 4);
    }

    @Override
    void assertBackup(long total) throws Exception {
        assertEquals(total, TestDb.queryLong(tx, "SELECT SUM(qty) FROM amounts_before_profiles"));
    }
}
