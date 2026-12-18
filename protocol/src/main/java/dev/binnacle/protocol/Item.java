package dev.binnacle.protocol;

import java.util.List;

/** One stack. slot is the index within its container. */
public record Item(int slot, String type, String name, int count, int damage, int maxDamage, List<String> enchants) {}
