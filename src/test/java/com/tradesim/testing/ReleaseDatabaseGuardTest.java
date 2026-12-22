package com.tradesim.testing;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static com.tradesim.testing.TestDatabaseGuard.*;

class ReleaseDatabaseGuardTest {
    @Test void refusesUnexpectedTargets() {
        var url = urlFor("11972");
        verifyServer(url, "trade_sim_test", 11972, "8.0.46");
        assertThrows(IllegalStateException.class, () -> urlFor("11971"));
        assertThrows(IllegalStateException.class, () -> verifyServer(url, "trade_sim", 11972, "8.0.46"));
        assertThrows(IllegalStateException.class, () -> verifyServer(url, "trade_sim_test", 3306, "8.0.46"));
        assertThrows(IllegalStateException.class, () -> verifyServer(url, "trade_sim_test", 11972, "26.10.0"));
        var cleanUrl = urlFor("11986");
        String cleanUuid = "2348f8db-fd73-11f1-84c0-00ff2aee923e";
        verifyServer(cleanUrl, "trade_sim_test", 11986, "8.0.46", cleanUuid, cleanUuid);
        assertThrows(IllegalStateException.class,
                () -> verifyServer(cleanUrl, "trade_sim_test", 11986, "8.0.46", cleanUuid, null));
        assertThrows(IllegalStateException.class,
                () -> verifyServer(cleanUrl, "trade_sim_test", 11986, "8.0.46", "unexpected", cleanUuid));
        var cleanRerunUrl = urlFor("11987");
        verifyServer(cleanRerunUrl, "trade_sim_test", 11987, "8.0.46", cleanUuid, cleanUuid);
        assertThrows(IllegalStateException.class,
                () -> verifyServer(cleanRerunUrl, "trade_sim_test", 11987, "8.0.46", cleanUuid, null));
    }

    @Test void mysql84CompatibilityTargetRequiresExactVersionAndUuid() {
        var url = urlFor("11988");
        String uuid = "6e5583be-2f7e-45dc-9976-761c8a0cd222";
        verifyServer(url, "trade_sim_test", 11988, "8.4.13", uuid, uuid);
        assertThrows(IllegalStateException.class,
                () -> verifyServer(url, "trade_sim_prod", 11988, "8.4.13", uuid, uuid));
        assertThrows(IllegalStateException.class,
                () -> verifyServer(url, "trade_sim_test", 11988, "8.4.13", uuid, null));
        assertThrows(IllegalStateException.class,
                () -> verifyServer(url, "trade_sim_test", 11988, "8.0.46", uuid, uuid));
    }
}
