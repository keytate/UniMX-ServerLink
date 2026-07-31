package com.kningc.serverlink.protocol.v2.payload;

import com.google.gson.JsonObject;
import java.util.Objects;
import java.util.UUID;

public record MinecraftToQq(UUID playerUuid, String playerName, String text) {
    public MinecraftToQq {
        Objects.requireNonNull(playerUuid, "playerUuid");
        Objects.requireNonNull(playerName, "playerName");
        Objects.requireNonNull(text, "text");
    }

    public JsonObject toJson() {
        JsonObject value = new JsonObject();
        value.addProperty("playerUuid", playerUuid.toString());
        value.addProperty("playerName", playerName);
        value.addProperty("text", text);
        return value;
    }
}
