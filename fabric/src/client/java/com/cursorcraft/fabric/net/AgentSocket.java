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

    private static final int CLOSURE_NORMAL = 1000;

    private final HttpClient http = HttpClient.newHttpClient();
    private final AtomicReference<WebSocket> socket = new AtomicReference<>();
    private final StringBuilder textBuffer = new StringBuilder();
    private volatile Consumer<JsonObject> handler = o -> {};
    /** True from {@link #close()} until the socket is gone so {@code onClose} does not report a spurious user error. */
    private volatile boolean expectClientClose;

    public void setHandler(Consumer<JsonObject> handler) {
        this.handler = handler;
    }

    public CompletableFuture<Void> connect(String host, int port) {
        if (socket.get() != null) return CompletableFuture.completedFuture(null);
        expectClientClose = false;
        final boolean[] disconnectReported = {false};
        URI uri = URI.create("ws://" + host + ":" + port);
        return http.newWebSocketBuilder()
                .buildAsync(uri, new WebSocket.Listener() {
                    @Override
                    public void onOpen(WebSocket webSocket) {
                        socket.set(webSocket);
                        // Java's WebSocket client is demand-driven: request the first message explicitly
                        // or the sidecar's initial "ready" event will never be delivered.
                        webSocket.request(1);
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
                        if (disconnectReported[0]) return;
                        disconnectReported[0] = true;
                        String msg = error.getMessage() != null ? error.getMessage() : "WebSocket error";
                        JsonObject err = new JsonObject();
                        err.addProperty("type", "error");
                        err.addProperty("code", "websocket_error");
                        err.addProperty("message", msg);
                        Minecraft.getInstance().execute(() -> handler.accept(err));
                    }

                    @Override
                    public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                        socket.set(null);
                        if (expectClientClose) {
                            expectClientClose = false;
                            return WebSocket.Listener.super.onClose(webSocket, statusCode, reason);
                        }
                        if (!disconnectReported[0]) {
                            disconnectReported[0] = true;
                            String r = reason == null || reason.isEmpty() ? "closed" : reason;
                            JsonObject err = new JsonObject();
                            err.addProperty("type", "error");
                            err.addProperty("code", "websocket_closed");
                            err.addProperty(
                                    "message",
                                    "Sidecar connection closed (code " + statusCode + "): " + r);
                            Minecraft.getInstance().execute(() -> handler.accept(err));
                        }
                        return WebSocket.Listener.super.onClose(webSocket, statusCode, reason);
                    }
                })
                .thenApply(ignored -> null);
    }

    /** @return true if the frame was queued; false if not connected. */
    public boolean send(JsonObject body) {
        WebSocket ws = socket.get();
        if (ws == null) return false;
        ws.sendText(body.toString(), true);
        return true;
    }

    public void ping() {
        JsonObject o = new JsonObject();
        o.addProperty("type", "ping");
        send(o);
    }

    public boolean sendSetApiKey(String key) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "setApiKey");
        o.addProperty("key", key);
        return send(o);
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

    public void sendListRepositories() {
        JsonObject o = new JsonObject();
        o.addProperty("type", "listRepositories");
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

    public void sendFollowUp(String uuid, String agentId, String prompt, boolean planMode) {
        String text = planMode ? "[Plan mode]\n" + prompt : prompt;
        JsonObject o = new JsonObject();
        o.addProperty("type", "followUp");
        o.addProperty("uuid", uuid);
        o.addProperty("agentId", agentId);
        o.addProperty("prompt", text);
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
        expectClientClose = true;
        WebSocket ws = socket.getAndSet(null);
        if (ws != null) {
            ws.sendClose(CLOSURE_NORMAL, "bye");
        } else {
            expectClientClose = false;
        }
    }

    public boolean isConnected() {
        return socket.get() != null;
    }
}
