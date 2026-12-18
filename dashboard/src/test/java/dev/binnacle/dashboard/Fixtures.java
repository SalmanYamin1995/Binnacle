package dev.binnacle.dashboard;

import dev.binnacle.protocol.PlayerState;
import java.util.List;

final class Fixtures {
    static PlayerState player(String uuid, boolean admin) {
        return new PlayerState(uuid, "name-" + uuid, true, admin, 0, "world", 1, 64, 2, "plains",
                20, 20, 20, 3, 0.5, "SURVIVAL", 30, List.of(), List.of(), List.of(), null, List.of(),
                java.util.Map.of("deaths", 3L));
    }
}
