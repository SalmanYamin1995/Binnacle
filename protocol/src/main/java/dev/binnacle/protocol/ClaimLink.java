package dev.binnacle.protocol;

/** A claim link the plugin registers for a player. Only the hash of the token is sent. */
public record ClaimLink(String tokenHash, String uuid, String name) {}
