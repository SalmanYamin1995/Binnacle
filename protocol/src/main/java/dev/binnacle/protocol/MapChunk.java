package dev.binnacle.protocol;

import java.util.List;

/** Top-down colours of one chunk (256 ARGB values, row by row from the north) and who was near it. */
public record MapChunk(String world, int x, int z, int[] colors, List<String> viewers) {}
