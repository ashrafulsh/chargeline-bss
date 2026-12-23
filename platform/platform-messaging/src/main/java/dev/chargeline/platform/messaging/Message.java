package dev.chargeline.platform.messaging;

public record Message(String key, String type, int schemaVersion, Object data) {}
