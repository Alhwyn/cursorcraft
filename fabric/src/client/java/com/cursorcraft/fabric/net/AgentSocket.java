package com.cursorcraft.fabric.net;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;

/**
 * WebSocket client to the Bun sidecar — mirrors plugin {@code BridgeClient} behavior; dispatches JSON
 * on the Minecraft client thread.
 */
public final class AgentSocket {

    private final HttpClient http = HttpClient.newHttpClient();
    private final AtomicReference<WebSocket> socket = new AtomicReference<>();
    private final StringBuilder textBuffer = new StringBuilder();
    private volatile Consumer<JsonObject> handler = o -> {};

    public void setHandler(Consumer<JsonObject> handler) {
        this.handler = handler;
    }

    public CompletableFuture<Void> connect(String host, int port) {
        if (socket.get() != null) return CompletableFuture.completedFuture(null);
        URI uri = URI.create("ws://" + host + ":" + port);
        return http.newWebSocketBuilder()
                .buildAsync(uri, new WebSocket.Listener() {
                    @Override
                    public void onOpen(WebSocket webSocket) {
                        socket.set(webSocket);
                    }

                    @Override
                    public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                        textBuffer.append(data);
                        if (last) {
                            String raw = textBuffer.toString();
                            textBuffer.setLength(0);
                            try {
                                JsonObject o = JsonParser.parseString(raw).getAsJsonObject();
                                Minecraft.getInstance().execute(() -> handler.accept(o));
                            } catch (Exception ex) {
                                JsonObject err = new JsonObject();
                                err.addProperty("type", "error");
                                err.addProperty("message", ex.getMessage());
                                Minecraft.getInstance().execute(() -> handler.accept(err));
                            }
                        }
                        return WebSocket.Listener.super.onText(webSocket, data, last);
                    }

                    @Override
                    public void onError(WebSocket webSocket, Throwable error) {
                        socket.set(null);
                        JsonObject err = new JsonObject();
                        err.addProperty("type", "error");
                        err.addProperty("message", error.getMessage());
                        Minecraft.getInstance().execute(() -> handler.accept(err));
                    }

                    @Override
                    public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                        socket.set(null);
                        return WebSocket.Listener.super.onClose(webSocket, statusCode, reason);
                    }
                })
                .thenApply(ignored -> null);
    }

    public void send(JsonObject body) {
        WebSocket ws = socket.get();
        if (ws == null) return;
        ws.sendText(body.toString(), true);
    }

    public void ping() {
        JsonObject o = new JsonObject();
        o.addProperty("type", "ping");
        send(o);
    }

    public void sendSetApiKey(String key) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "setApiKey");
        o.addProperty("key", key);
        send(o);
    }

    public void sendListAgents(Integer limit, String cursor) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "listAgents");
        if (limit != null) o.addProperty("limit", limit);
        if (cursor != null && !cursor.isEmpty()) o.addProperty("cursor", cursor);
        send(o);
    }

    public void sendMe() {
        JsonObject o = new JsonObject();
        o.addProperty("type", "me");
        send(o);
    }

    public void sendGetAgent(String id) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "getAgent");
        o.addProperty("id", id);
        send(o);
    }

    public void sendGetConversation(String id) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "getConversation");
        o.addProperty("id", id);
        send(o);
    }

    public void sendGetArtifacts(String id) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "getArtifacts");
        o.addProperty("id", id);
        send(o);
    }

    public void sendStopV0(String id) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "stopV0");
        o.addProperty("id", id);
        send(o);
    }

    public void sendDeleteV0(String id) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "deleteV0");
        o.addProperty("id", id);
        send(o);
    }

    public void sendPrompt(
            String uuid,
            String prompt,
            String mode,
            String model,
            boolean planMode,
            String targetAgentId,
            String cloudRepo,
            String cloudRef) {
        String text = planMode ? "[Plan mode]\n" + prompt : prompt;
        JsonObject o = new JsonObject();
        o.addProperty("type", "send");
        o.addProperty("uuid", uuid);
        o.addProperty("prompt", text);
        o.addProperty("mode", mode);
        o.addProperty("model", model);
        if (targetAgentId != null && !targetAgentId.isEmpty()) {
            o.addProperty("targetAgentId", targetAgentId);
        }
        if ("cloud".equals(mode)
                && (targetAgentId == null || targetAgentId.isEmpty())
                && cloudRepo != null
                && !cloudRepo.isBlank()) {
            JsonObject repo = new JsonObject();
            repo.addProperty("url", cloudRepo.trim());
            String ref = (cloudRef == null || cloudRef.isBlank()) ? "main" : cloudRef.trim();
            repo.addProperty("startingRef", ref);
            JsonArray repos = new JsonArray();
            repos.add(repo);
            o.add("repos", repos);
        }
        send(o);
    }

    public void cancel(String uuid, String agentId, String runId, String mode) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "cancel");
        o.addProperty("uuid", uuid);
        o.addProperty("agentId", agentId);
        o.addProperty("runId", runId);
        o.addProperty("mode", mode);
        send(o);
    }

    public void close() {
        WebSocket ws = socket.getAndSet(null);
        if (ws != null) ws.sendClose(WebSocket.NORMAL_CLOSURE, "bye");
    }

    public boolean isConnected() {
        return socket.get() != null;
    }
}
