package com.cursorcraft;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.jetbrains.annotations.Nullable;

/** WebSocket client to the Bun agent sidecar with simple reconnect. */
public final class BridgeClient {

    private final HttpClient http = HttpClient.newHttpClient();
    private final URI uri;
    private final AtomicReference<WebSocket> socket = new AtomicReference<>();
    private final StringBuilder textBuffer = new StringBuilder();
    private volatile Consumer<String> messageHandler = _ -> {};

    public BridgeClient(String host, int port) {
        this.uri = URI.create("ws://" + host + ":" + port);
    }

    public void setMessageHandler(Consumer<String> handler) {
        this.messageHandler = handler;
    }

    public CompletableFuture<Void> connectAsync() {
        if (socket.get() != null) return CompletableFuture.completedFuture(null);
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
                            String msg = textBuffer.toString();
                            textBuffer.setLength(0);
                            messageHandler.accept(msg);
                        }
                        return WebSocket.Listener.super.onText(webSocket, data, last);
                    }

                    @Override
                    public void onError(WebSocket webSocket, Throwable error) {
                        socket.set(null);
                    }

                    @Override
                    public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                        socket.set(null);
                        return WebSocket.Listener.super.onClose(webSocket, statusCode, reason);
                    }
                })
                .thenApply(_ -> null);
    }

    public void send(JsonObject body) {
        WebSocket ws = socket.get();
        if (ws == null) return;
        byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
        ws.sendText(new String(bytes, StandardCharsets.UTF_8), true);
    }

    public void sendPing() {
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

    public void sendPrompt(
            String playerUuid,
            String prompt,
            String mode,
            @Nullable String model,
            @Nullable JsonElement repos,
            @Nullable Boolean autoCreatePR) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "send");
        o.addProperty("uuid", playerUuid);
        o.addProperty("prompt", prompt);
        o.addProperty("mode", mode);
        if (model != null) o.addProperty("model", model);
        if (repos != null) o.add("repos", repos);
        if (autoCreatePR != null) o.addProperty("autoCreatePR", autoCreatePR);
        send(o);
    }

    public void cancel(String playerUuid, String agentId, String runId, String mode) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "cancel");
        o.addProperty("uuid", playerUuid);
        o.addProperty("agentId", agentId);
        o.addProperty("runId", runId);
        o.addProperty("mode", mode);
        send(o);
    }

    public void close() {
        WebSocket ws = socket.getAndSet(null);
        if (ws != null) ws.sendClose(WebSocket.NORMAL_CLOSURE, "bye");
    }

    public static JsonObject parse(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }
}
