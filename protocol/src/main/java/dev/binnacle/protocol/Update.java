package dev.binnacle.protocol;

import java.util.List;

/** full means "these are all the players online right now". */
public record Update(boolean full, List<PlayerState> players, List<String> operators) {
    public Update(boolean full, List<PlayerState> players) {
        this(full, players, null);
    }
}
