package com.cursorcraft.fabric.ui;

import com.cursorcraft.fabric.CursorcraftConfig;
import com.cursorcraft.fabric.net.AgentSocket;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonElement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/**
 * Connect (API key) then Cursor-style shell: agents list, transcript, side status, composer.
 */
public final class Cursor3Screen extends Screen {

    private static final int BG = 0xFF121212;
    private static final int PANE_BORDER = 0xFF2D2D2D;
    private static final int TEXT_MAIN = 0xFFE8E8E8;
    private static final int TEXT_MUTED = 0xFF9AA0A6;
    private static final int ACCENT = 0xFF6C9EFF;
    private static final int SEL_BG = 0xFF2A3A5C;
    /** Composer-style “pending review” strip under the header (badge + actions). */
    private static final int REVIEW_STRIP_HEIGHT = 30;
    private static final int REVIEW_BADGE_BG = 0xFF3D4F6B;
    private static final long KEY_VALIDATION_TIMEOUT_MS = 15_000L;
    private static final int CHAT_LABEL_ROW = 14;
    private static final int API_KEY_BUTTON_H = 20;
    private static final int API_KEY_BUTTON_W = 110;
    /** Filled behind title + key lines + API key button; avoids text bleeding into the transcript. */
    private static final int HEADER_BAND_BG = 0xE016181C;
    private static final String API_KEY_HINT =
            "Set CURSOR_API_KEY in .env or use the API key button below.";

    private static final String[] MODELS = {
        "default", "composer-2", "gpt-5.2", "claude-4-sonnet-thinking",
    };

    private final AgentSocket socket = new AgentSocket();
    private EditBox apiKeyBox;
    private EditBox promptBox;
    private EditBox cloudRepoBox;
    private EditBox cloudRefBox;
    private Button connectBtn;
    private Button planChip;
    private Button modelChip;
    private Button modeChip;
    private Button sendBtn;
    private Button stopBtn;
    private Button endAgentBtn;
    private Button deleteAgentBtn;
    private Button refreshAgentsBtn;
    private Button nextPageBtn;
    /** Opens Connect / paste key flow (main shell only). */
    private Button apiKeyOpenBtn;

    private boolean planMode = true;
    private int modelIndex = 0;
    /** setup = paste API key (when sidecar has no key). */
    private boolean setupMode = false;
    private boolean sidecarKeyConfigured = false;

    private final List<String> transcript = new ArrayList<>();
    private final StringBuilder streamBuf = new StringBuilder();
    private String thinkingLine = "";
    private int transcriptScroll = 0;

    private String connectionStatus = "…";
    /** Non-secret: sidecar has a key on disk/env vs not. */
    private String apiKeyStatusLine = "";
    /** Masked or label-only account info from /v0/me (never a secret). */
    private String accountLabel = "";
    private String profileRefDisplay = "";
    private String profileBranchDisplay = "";

    private String runStatus = "—";
    private String lastRunId = "";
    private String cloudAgentId = "";
    private final List<String> toolLines = new ArrayList<>();
    private final List<String> artifactLines = new ArrayList<>();
    private String agentsNextCursor = "";
    private long keyValidationStartedAtMs = 0L;
    private boolean haveSeenReady;
    private boolean sentInitialPing;

    private final List<AgentItem> agents = new ArrayList<>();
    private int selectedAgentIndex = -1;

    private int trLeft, trTop, trRight, trBottom;
    private int transcriptInnerTop;
    private int transcriptMaxScroll;
    private int agentColLeft, agentColRight, agentListTop, agentListBottom;
    private int lineHeight = 9;

    private boolean reviewBannerVisible;
    private int reviewBadgeCount;
    private int reviewStripTop;
    private int reviewStripBottom;
    private int reviewHitDismissLeft;
    private int reviewHitDismissRight;
    private int reviewHitJumpLeft;
    private int reviewHitJumpRight;

    public Cursor3Screen() {
        super(Component.literal("cursorcraft"));
    }

    @Override
    protected void init() {
        clearWidgets();
        super.init();
        lineHeight = font.lineHeight + 1;

        socket.setHandler(this::onWire);
        if (!socket.isConnected()) {
            socket.connect(CursorcraftConfig.INSTANCE.host, CursorcraftConfig.INSTANCE.port)
                    .exceptionally(
                            e -> {
                                connectionStatus = e.getCause() != null
                                        ? e.getCause().getMessage()
                                        : e.getMessage();
                                return null;
                            });
        }

        for (int i = 0; i < MODELS.length; i++) {
            if (MODELS[i].equals(CursorcraftConfig.INSTANCE.model)) {
                modelIndex = i;
                break;
            }
        }

        if (setupMode) {
            initSetupWidgets();
        } else {
            initMainWidgets();
        }
    }

    private void initSetupWidgets() {
        int w = Math.min(280, this.width - 40);
        int cx = this.width / 2 - w / 2;
        int cy = this.height / 2 - 50;

        connectionStatus = "Enter your Cursor API key (stored only in the sidecar on this PC).";
        apiKeyBox = new EditBox(font, cx, cy + 10, w, 18, Component.literal("API key"));
        apiKeyBox.setMaxLength(512);
        apiKeyBox.setHint(Component.literal("Cursor API key"));

        connectBtn = Button.builder(Component.literal("Connect"), b -> doConnect())
                .bounds(cx, cy + 36, w, 20)
                .build();
        connectBtn.active = socket.isConnected();

        addRenderableWidget(apiKeyBox);
        addRenderableWidget(connectBtn);
    }

    private void doConnect() {
        if (apiKeyBox == null) return;
        if (!socket.isConnected()) {
            connectionStatus = "Sidecar websocket is not connected yet. Please wait.";
            socket.connect(CursorcraftConfig.INSTANCE.host, CursorcraftConfig.INSTANCE.port)
                    .exceptionally(
                            e -> {
                                connectionStatus = e.getCause() != null
                                        ? e.getCause().getMessage()
                                        : e.getMessage();
                                return null;
                            });
            return;
        }
        String k = apiKeyBox.getValue().trim();
        if (k.isEmpty()) {
            connectionStatus = "Key cannot be empty.";
            return;
        }
        connectionStatus = "Validating…";
        keyValidationStartedAtMs = System.currentTimeMillis();
        socket.sendSetApiKey(k);
    }

    private void initMainWidgets() {
        Layout L = layout();
        int bottomY = L.bottomY;
        int centerLeft = L.centerLeft;
        int centerRight = L.centerRight;
        int centerW = L.centerW;

        cloudRepoBox = new EditBox(
                font,
                centerLeft + 4,
                L.repoRowY,
                Math.max(80, centerW - 200),
                16,
                Component.literal("Repo"));
        cloudRepoBox.setMaxLength(2048);
        cloudRepoBox.setValue(
                CursorcraftConfig.INSTANCE.cloudRepo == null
                        ? ""
                        : CursorcraftConfig.INSTANCE.cloudRepo);
        cloudRepoBox.setHint(Component.literal("https://github.com/org/repo"));
        boolean cloud = isCloud();
        cloudRepoBox.setVisible(cloud);
        if (!cloud) cloudRepoBox.setX(Integer.MIN_VALUE);

        cloudRefBox = new EditBox(font, centerRight - 100, L.repoRowY, 90, 16, Component.literal("Ref"));
        cloudRefBox.setMaxLength(200);
        cloudRefBox.setValue(
                CursorcraftConfig.INSTANCE.cloudRef == null || CursorcraftConfig.INSTANCE.cloudRef.isEmpty()
                        ? "main"
                        : CursorcraftConfig.INSTANCE.cloudRef);
        cloudRefBox.setVisible(cloud);
        if (!cloud) cloudRefBox.setX(Integer.MIN_VALUE);

        int bx = centerRight - 240;
        promptBox = new EditBox(
                font,
                centerLeft + 4,
                bottomY + 18,
                Math.max(120, centerW - 300),
                18,
                Component.literal("Prompt"));
        promptBox.setMaxLength(32_000);
        promptBox.setHint(Component.literal("Ask Cursor…"));

        planChip = Button.builder(
                        Component.literal(planModeChipButtonLabel()),
                        b -> {
                            planMode = !planMode;
                            b.setMessage(Component.literal(planModeChipButtonLabel()));
                        })
                .bounds(bx, bottomY + 16, 56, 20)
                .build();

        modelChip = Button.builder(Component.literal(labelModel()), b -> {
                    modelIndex = (modelIndex + 1) % MODELS.length;
                    b.setMessage(Component.literal(labelModel()));
                    CursorcraftConfig.INSTANCE.model = MODELS[modelIndex % MODELS.length];
                    CursorcraftConfig.save();
                })
                .bounds(bx + 56, bottomY + 16, 120, 20)
                .build();

        modeChip = Button.builder(Component.literal(modeLabel()), b -> {
                    if ("local".equals(CursorcraftConfig.INSTANCE.mode)) {
                        CursorcraftConfig.INSTANCE.mode = "cloud";
                    } else {
                        CursorcraftConfig.INSTANCE.mode = "local";
                    }
                    b.setMessage(Component.literal(modeLabel()));
                    CursorcraftConfig.save();
                    reinitModeLayout();
                })
                .bounds(bx - 64, bottomY + 16, 56, 20)
                .build();

        sendBtn = Button.builder(Component.literal("Send"), b -> doSend())
                .bounds(bx + 200, bottomY + 16, 48, 20)
                .build();

        stopBtn = Button.builder(Component.literal("Stop run"), b -> doStop())
                .bounds(bx + 252, bottomY + 16, 56, 20)
                .build();

        endAgentBtn = Button.builder(Component.literal("End agent"), b -> {
                    if (selectedAgent() != null) socket.sendStopV0(selectedAgent().id);
                })
                .bounds(bx + 312, bottomY + 16, 64, 20)
                .build();

        deleteAgentBtn = Button.builder(Component.literal("Delete"), b -> {
                    if (selectedAgent() != null) {
                        socket.sendDeleteV0(selectedAgent().id);
                        agents.clear();
                        selectedAgentIndex = -1;
                    }
                })
                .bounds(bx + 380, bottomY + 16, 48, 20)
                .build();

        refreshAgentsBtn = Button.builder(Component.literal("↻"), b -> requestAgentsPage(null))
                .bounds(L.leftColRight - 20, L.top + 4, 18, 14)
                .build();

        nextPageBtn = Button.builder(Component.literal("…"), b -> {
                    if (agentsNextCursor != null && !agentsNextCursor.isEmpty()) {
                        requestAgentsPage(agentsNextCursor);
                    }
                })
                .bounds(L.leftColRight - 44, L.top + 4, 20, 14)
                .build();

        int maxHeaderPx = centerHeaderMaxPx(L);
        int headerTextH = measureCenterHeaderTextOnlyHeight(maxHeaderPx);
        int btnX = L.pad + L.leftW + 8;
        int buttonY = L.top + 8 + headerTextH + 6;
        apiKeyOpenBtn = Button.builder(Component.literal("API key…"), b -> {
                    setupMode = true;
                    init();
                })
                .bounds(btnX, buttonY, API_KEY_BUTTON_W, API_KEY_BUTTON_H)
                .build();

        addRenderableWidget(cloudRepoBox);
        addRenderableWidget(cloudRefBox);
        addRenderableWidget(promptBox);
        addRenderableWidget(planChip);
        addRenderableWidget(modelChip);
        addRenderableWidget(modeChip);
        addRenderableWidget(sendBtn);
        addRenderableWidget(stopBtn);
        addRenderableWidget(endAgentBtn);
        addRenderableWidget(deleteAgentBtn);
        addRenderableWidget(refreshAgentsBtn);
        addRenderableWidget(nextPageBtn);
        addRenderableWidget(apiKeyOpenBtn);
        if (!isCloud()) {
            endAgentBtn.active = false;
            deleteAgentBtn.active = false;
        }

        planChip.setMessage(Component.literal(planModeChipButtonLabel()));
        modelChip.setMessage(Component.literal(labelModel()));
        modeChip.setMessage(Component.literal(modeLabel()));
        if (sidecarKeyConfigured) {
            requestAgentsPage(null);
            socket.sendMe();
        }
        if (socket.isConnected()) {
            sentInitialPing = true;
            socket.ping();
        } else {
            sentInitialPing = false;
        }
    }

    private void reinitModeLayout() {
        if (setupMode) return;
        int idx = modelIndex;
        String pm = CursorcraftConfig.INSTANCE.mode;
        init();
        modelIndex = idx;
        if (pm != null) CursorcraftConfig.INSTANCE.mode = pm;
    }

    private void requestAgentsPage(String cursor) {
        if (!isCloud() || !sidecarKeyConfigured) return;
        connectionStatus = "Loading agents…";
        socket.sendListAgents(25, cursor);
    }

    private boolean isCloud() {
        return "cloud".equals(CursorcraftConfig.INSTANCE.mode);
    }

    private String modeLabel() {
        return isCloud() ? "Cloud" : "Local";
    }

    private String labelModel() {
        String m = MODELS[modelIndex % MODELS.length];
        if (m.length() > 16) return m.substring(0, 14) + "…";
        return m;
    }

    /** Shown on the plan chip: Plan = sendPrompt adds [Plan mode] prefix; Ask = no prefix. */
    private String planModeChipButtonLabel() {
        return planMode ? "Plan" : "Ask";
    }

    private AgentItem selectedAgent() {
        if (selectedAgentIndex < 0 || selectedAgentIndex >= agents.size()) return null;
        return agents.get(selectedAgentIndex);
    }

    private String clientUuid() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) return mc.player.getUUID().toString();
        var id = mc.getUser().getProfileId();
        if (id != null) return id.toString();
        return UUID.randomUUID().toString();
    }

    private void doSend() {
        if (promptBox == null) return;
        String text = promptBox.getValue().trim();
        if (text.isEmpty()) return;
        transcript.add("§fYou §8· §7" + text.replace("\n", " "));
        transcript.add("");
        streamBuf.setLength(0);
        thinkingLine = "";
        clearReviewBanner();
        promptBox.setValue("");
        String tid = (isCloud() && selectedAgent() != null) ? selectedAgent().id : "";
        String cr = cloudRepoBox != null ? cloudRepoBox.getValue() : "";
        String cref = cloudRefBox != null ? cloudRefBox.getValue() : "main";
        if (isCloud()) {
            CursorcraftConfig.INSTANCE.cloudRepo = cr;
            CursorcraftConfig.INSTANCE.cloudRef = cref;
            CursorcraftConfig.save();
        }
        socket.sendPrompt(
                clientUuid(),
                text,
                CursorcraftConfig.INSTANCE.mode,
                MODELS[modelIndex % MODELS.length],
                planMode,
                tid,
                cr,
                cref);
        transcriptScroll = 0;
    }

    private void doStop() {
        socket.cancel(
                clientUuid(),
                cloudAgentId.isEmpty() ? "na" : cloudAgentId,
                lastRunId.isEmpty() ? "na" : lastRunId,
                CursorcraftConfig.INSTANCE.mode);
    }

    private void onWire(JsonObject o) {
        if (!isStillOpen()) return;
        String type = o.has("type") ? o.get("type").getAsString() : "";
        switch (type) {
            case "ready" -> {
                haveSeenReady = true;
                keyValidationStartedAtMs = 0L;
                if (o.has("apiKeyConfigured")
                        && o.get("apiKeyConfigured").getAsBoolean()) {
                    sidecarKeyConfigured = true;
                    apiKeyStatusLine = "API key: OK (sidecar)";
                    connectionStatus = isCloud() ? "Connected (cloud)" : "Connected (local)";
                    if (setupMode) {
                        setupMode = false;
                        init();
                    } else {
                        if (isCloud()) {
                            requestAgentsPage(null);
                        }
                        socket.sendMe();
                    }
                } else {
                    sidecarKeyConfigured = false;
                    apiKeyStatusLine = "API key: not set";
                    connectionStatus = "Add API key (sidecar) below";
                    setupMode = true;
                    init();
                }
            }
            case "keyOk" -> {
                haveSeenReady = true;
                keyValidationStartedAtMs = 0L;
                sidecarKeyConfigured = true;
                apiKeyStatusLine = "API key: OK (sidecar)";
                connectionStatus = "Key saved. Loading…";
                setupMode = false;
                init();
            }
            case "me" -> {
                accountLabel = "";
                if (o.has("data") && o.get("data").isJsonObject()) {
                    JsonObject d = o.getAsJsonObject("data");
                    String u = g(d, "userEmail");
                    if (u.isEmpty()) u = g(d, "email");
                    String n = g(d, "apiKeyName");
                    if (n.isEmpty()) n = g(d, "name");
                    if (!u.isEmpty()) {
                        if (u.length() > 6 && u.contains("@")) {
                            int at = u.indexOf("@");
                            accountLabel = "Account: " + u.substring(0, 1) + "***@" + u.substring(at + 1);
                        } else {
                            accountLabel = "Account: " + u;
                        }
                    } else if (!n.isEmpty()) {
                        accountLabel = "Key: " + shorten(n, 20);
                    }
                }
            }
            case "agentProfile" -> {
                profileRefDisplay = "";
                profileBranchDisplay = "";
                if (o.has("data") && o.get("data").isJsonObject()) {
                    JsonObject d = o.getAsJsonObject("data");
                    String id = g(d, "id");
                    if (d.has("target") && d.get("target").isJsonObject()) {
                        JsonObject t = d.getAsJsonObject("target");
                        profileBranchDisplay = g(t, "branchName");
                    }
                    if (d.has("source") && d.get("source").isJsonObject()) {
                        JsonObject s = d.getAsJsonObject("source");
                        profileRefDisplay = g(s, "ref");
                    }
                    boolean forSelection =
                            id.isEmpty() || (selectedAgent() != null && id.equals(selectedAgent().id));
                    if (forSelection && isCloud() && selectedAgent() != null
                            && d.has("source")
                            && d.get("source").isJsonObject()) {
                        JsonObject s = d.getAsJsonObject("source");
                        String rUrl = g(s, "repository");
                        if (rUrl.isEmpty()) rUrl = g(s, "url");
                        if (!rUrl.isEmpty() && cloudRepoBox != null) {
                            cloudRepoBox.setValue(rUrl);
                            CursorcraftConfig.INSTANCE.cloudRepo = rUrl;
                        }
                        String ref = g(s, "ref");
                        if (!ref.isEmpty() && cloudRefBox != null) {
                            cloudRefBox.setValue(ref);
                            CursorcraftConfig.INSTANCE.cloudRef = ref;
                        } else if (cloudRefBox != null && !profileBranchDisplay.isEmpty()) {
                            cloudRefBox.setValue(profileBranchDisplay);
                            CursorcraftConfig.INSTANCE.cloudRef = profileBranchDisplay;
                        }
                        CursorcraftConfig.save();
                    }
                }
            }
            case "agents" -> {
                agents.clear();
                if (o.has("items") && o.get("items").isJsonArray()) {
                    for (JsonElement el : o.getAsJsonArray("items")) {
                        if (el.isJsonObject()) {
                            JsonObject a = el.getAsJsonObject();
                            agents.add(
                                    new AgentItem(
                                            g(a, "id"),
                                            g(a, "name"),
                                            g(a, "status"),
                                            g(a, "repository")));
                        }
                    }
                }
                if (o.has("nextCursor") && !o.get("nextCursor").isJsonNull()) {
                    agentsNextCursor = o.get("nextCursor").getAsString();
                } else {
                    agentsNextCursor = "";
                }
                if (nextPageBtn != null) {
                    nextPageBtn.active = agentsNextCursor != null && !agentsNextCursor.isEmpty();
                }
                connectionStatus = isCloud() ? "Ready (" + agents.size() + " agents)" : "Ready";
            }
            case "conversation" -> {
                transcript.clear();
                if (o.has("data") && o.get("data").isJsonObject()) {
                    JsonObject data = o.getAsJsonObject("data");
                    if (data.has("messages") && data.get("messages").isJsonArray()) {
                        for (JsonElement m : data.getAsJsonArray("messages")) {
                            if (m.isJsonObject()) {
                                JsonObject msg = m.getAsJsonObject();
                                String t = g(msg, "type");
                                String te = g(msg, "text");
                                if (t.contains("user")) {
                                    transcript.add("§fYou §8· §7" + te.replace("\n", " "));
                                } else {
                                    transcript.add("§bCursor §8· §7" + te.replace("\n", " ").trim());
                                }
                            }
                        }
                    }
                }
            }
            case "artifacts" -> {
                artifactLines.clear();
                if (o.has("data") && o.get("data").isJsonObject()) {
                    JsonObject data = o.getAsJsonObject("data");
                    if (data.has("artifacts") && data.get("artifacts").isJsonArray()) {
                        JsonArray ar = data.getAsJsonArray("artifacts");
                        for (int i = 0; i < Math.min(8, ar.size()); i++) {
                            JsonElement e = ar.get(i);
                            if (e.isJsonObject()) {
                                JsonObject a = e.getAsJsonObject();
                                artifactLines.add(
                                        a.has("absolutePath")
                                                ? a.get("absolutePath").getAsString()
                                                : "?");
                            }
                        }
                    }
                }
            }
            case "v0stopOk" -> runStatus = "agent stopped";
            case "v0deleteOk" -> {
                if (o.has("id")) {
                    String id = o.get("id").getAsString();
                    boolean wasSel = selectedAgent() != null && id.equals(selectedAgent().id);
                    agents.removeIf(a -> a.id.equals(id));
                    if (wasSel) {
                        selectedAgentIndex = -1;
                    } else {
                        if (selectedAgentIndex >= agents.size()) {
                            selectedAgentIndex = agents.isEmpty() ? -1 : agents.size() - 1;
                        }
                    }
                }
                runStatus = "agent deleted";
            }
            case "error" -> {
                String code = o.has("code") ? o.get("code").getAsString() : "";
                if ("missing_api_key".equals(code)
                        || "invalid_key".equals(code)
                        || "bad_key".equals(code)
                        || "cursor_api_timeout".equals(code)
                        || "cursor_api_network_error".equals(code)) {
                    keyValidationStartedAtMs = 0L;
                    sidecarKeyConfigured = false;
                    apiKeyStatusLine = "API key: not set";
                    accountLabel = "";
                    connectionStatus = o.has("message")
                            ? o.get("message").getAsString()
                            : "Key error";
                    setupMode = true;
                    init();
                } else {
                    connectionStatus = o.has("message") ? o.get("message").getAsString() : "error";
                }
            }
            case "meta" -> {
                if (o.has("agentId")) cloudAgentId = o.get("agentId").getAsString();
                if (o.has("runId")) lastRunId = o.get("runId").getAsString();
            }
            case "text" -> {
                if (o.has("runId")) lastRunId = o.get("runId").getAsString();
                streamBuf.append(o.get("delta").getAsString());
            }
            case "thinking" -> {
                thinkingLine = o.get("delta").getAsString();
                if (o.has("runId")) lastRunId = o.get("runId").getAsString();
            }
            case "tool" -> {
                String line = o.get("name").getAsString() + " — " + o.get("status").getAsString();
                toolLines.add(line);
                if (toolLines.size() > 10) toolLines.removeFirst();
                if (o.has("runId")) lastRunId = o.get("runId").getAsString();
            }
            case "status" -> {
                runStatus = o.get("status").getAsString();
                if (o.has("runId")) lastRunId = o.get("runId").getAsString();
            }
            case "done" -> {
                if (o.has("runId")) lastRunId = o.get("runId").getAsString();
                if (!streamBuf.isEmpty()) {
                    transcript.add(wrapAssistant(streamBuf.toString()));
                    transcript.add("");
                    streamBuf.setLength(0);
                }
                thinkingLine = "";
                String st = o.has("status") ? o.get("status").getAsString() : "done";
                runStatus = st;
                if (isReviewableCompletion(st)) {
                    reviewBadgeCount = Math.min(99, reviewBadgeCount + 1);
                    reviewBannerVisible = true;
                }
            }
            default -> { }
        }
    }

    private static String g(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : "";
    }

    private boolean isStillOpen() {
        return Minecraft.getInstance().screen == this;
    }

    private static String wrapAssistant(String raw) {
        String body = raw.replace("\n", " ").trim();
        if (body.length() > 600) body = body.substring(0, 597) + "…";
        return "§bCursor §8· §7" + body;
    }

    private void clearReviewBanner() {
        reviewBannerVisible = false;
        reviewBadgeCount = 0;
    }

    /** True when the run finished in a state worth surfacing as “ready for review” (IDE-style). */
    private static boolean isReviewableCompletion(String status) {
        if (status == null || status.isBlank()) return true;
        String u = status.toUpperCase(Locale.ROOT);
        if (u.contains("CANCEL")) return false;
        if (u.contains("FAIL")) return false;
        if (u.contains("ERROR")) return false;
        if (u.contains("ABORT")) return false;
        return true;
    }

    private int measureTranscriptContentHeight(int maxWrapPx) {
        int y = 0;
        for (String line : transcript) {
            for (String w : wordWrap(line, maxWrapPx)) {
                y += font.lineHeight + 1;
            }
        }
        if (!streamBuf.isEmpty()) {
            for (String w : wordWrap("§b… §7" + streamBuf, maxWrapPx)) {
                y += font.lineHeight + 1;
            }
        }
        if (!thinkingLine.isEmpty()) {
            y += font.lineHeight + 1;
        }
        return y;
    }

    private record AgentItem(String id, String name, String status, String repository) { }

    private Layout layout() {
        int pad = Math.max(6, this.width / 100);
        int leftW = Math.max(100, (this.width * 18) / 100);
        int rightW = Math.max(120, (this.width * 24) / 100);
        int top = Math.max(20, (this.height * 3) / 100);
        int bottomBar = Math.clamp((this.height * 2) / 9, 52, 78);
        int bottomY = this.height - bottomBar;
        int centerLeft = pad + leftW + 4;
        int centerRight = this.width - pad - rightW - 4;
        int centerW = Math.max(40, centerRight - centerLeft);
        int repoRowY = bottomY - 24;
        return new Layout(pad, leftW, rightW, top, bottomY, centerLeft, centerRight, centerW, repoRowY, pad + leftW);
    }

    private record Layout(
            int pad,
            int leftW,
            int rightW,
            int top,
            int bottomY,
            int centerLeft,
            int centerRight,
            int centerW,
            int repoRowY,
            int leftColRight) { }

    @Override
    public void resize(int w, int h) {
        super.resize(w, h);
        init();
    }

    @Override
    public void tick() {
        super.tick();
        if (setupMode && connectBtn != null) {
            connectBtn.active = socket.isConnected();
        }
        if (setupMode
                && keyValidationStartedAtMs > 0L
                && (System.currentTimeMillis() - keyValidationStartedAtMs) > KEY_VALIDATION_TIMEOUT_MS) {
            keyValidationStartedAtMs = 0L;
            connectionStatus = "Validation timed out. Check sidecar log and network, then retry.";
        }
        if (!setupMode) {
            if (socket.isConnected() && !sentInitialPing) {
                sentInitialPing = true;
                socket.ping();
            }
            if (apiKeyOpenBtn != null) {
                Layout L = layout();
                int mpx = centerHeaderMaxPx(L);
                int h = measureCenterHeaderTextOnlyHeight(mpx);
                int by = L.top + 8 + h + 6;
                int bx = L.pad + L.leftW + 8;
                apiKeyOpenBtn.setX(bx);
                apiKeyOpenBtn.setY(by);
            }
        }
    }

    @Override
    public void extractRenderState(
            GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        if (setupMode) {
            graphics.fill(0, 0, width, height, 0xE0101010);
            int w = Math.min(280, this.width - 40);
            int cx = this.width / 2 - w / 2;
            int cy = this.height / 2 - 50;
            graphics.text(
                    font, "Connect to Cursor (sidecar)", this.width / 2 - 100, cy - 8, ACCENT, false);
            int statusY = cy + 64;
            int maxW = w - 4;
            int sy = statusY;
            for (String line : wordWrap(connectionStatus, maxW)) {
                graphics.text(font, line, cx + 4, sy, TEXT_MUTED, false);
                sy += lineHeight + 1;
            }
            super.extractRenderState(graphics, mouseX, mouseY, delta);
            return;
        }

        Layout L = layout();
        int leftW = L.leftW;
        int rightW = L.rightW;
        int pad = L.pad;
        int top = L.top;
        int bottomBar = height - L.bottomY;
        int xL0 = pad;
        int xL1 = pad + leftW;
        int xR0 = width - pad - rightW;
        int xR1 = width - pad;
        int y0 = top;
        int y1 = L.bottomY;

        agentColLeft = xL0;
        agentColRight = xL1;
        agentListTop = y0 + 22;
        agentListBottom = y1 - 4;

        graphics.fill(0, 0, width, height, 0xD0101010);

        graphics.fill(xL0, y0, xL1, y1, BG);
        graphics.fill(xL0, y0, xL1, y0 + 1, PANE_BORDER);
        graphics.fill(xL1 + 4, y0, xR0 - 4, y1, BG);
        graphics.fill(xL1 + 4, y0, xR0 - 4, y0 + 1, PANE_BORDER);
        graphics.fill(xR0, y0, xR1, y1, BG);
        graphics.fill(xR0, y0, xR1, y0 + 1, PANE_BORDER);

        graphics.text(font, "Agents", xL0 + 6, y0 + 6, ACCENT, false);
        if (isCloud() && !agents.isEmpty()) {
            int ly = agentListTop;
            for (int i = 0; i < agents.size(); i++) {
                AgentItem a = agents.get(i);
                int rowH = lineHeight * 2 + 2;
                if (i == selectedAgentIndex) {
                    graphics.fill(
                            xL0 + 2, ly - 1, xL1 - 2, ly + rowH, SEL_BG);
                }
                String s = shorten(a.name, 14);
                graphics.text(font, s, xL0 + 4, ly, TEXT_MAIN, false);
                graphics.text(font, a.status, xL0 + 4, ly + lineHeight, TEXT_MUTED, false);
                ly += rowH + 1;
            }
        } else if (isCloud()) {
            graphics.text(font, "No agents (↻)", xL0 + 4, agentListTop, TEXT_MUTED, false);
        } else {
            graphics.text(font, "· local mode", xL0 + 4, agentListTop, TEXT_MUTED, false);
        }

        trLeft = xL1 + 8;
        trRight = xR0 - 12;
        trBottom = y1 - 8;

        int maxHeaderPx = centerHeaderMaxPx(L);
        int headerTextH = measureCenterHeaderTextOnlyHeight(maxHeaderPx);
        int headerBtnY = y0 + 8 + headerTextH + 6;
        int headerBandBottom = headerBtnY + API_KEY_BUTTON_H + 4;
        graphics.fill(xL1 + 4, y0, xR0 - 4, headerBandBottom, HEADER_BAND_BG);

        int hx = xL1 + 8;
        int hy = y0 + 8;
        for (String line : wordWrap("cursorcraft", maxHeaderPx)) {
            graphics.text(font, line, hx, hy, TEXT_MAIN, false);
            hy += lineHeight + 1;
        }
        for (String line : wordWrap(connectionStatus, maxHeaderPx)) {
            graphics.text(font, line, hx, hy, TEXT_MUTED, false);
            hy += lineHeight + 1;
        }
        for (String line : wordWrap(getKeyStatusLine(), maxHeaderPx)) {
            graphics.text(font, line, hx, hy, TEXT_MUTED, false);
            hy += lineHeight + 1;
        }
        for (String line : wordWrap(API_KEY_HINT, maxHeaderPx)) {
            graphics.text(font, line, hx, hy, TEXT_MUTED, false);
            hy += lineHeight + 1;
        }
        if (!accountLabel.isEmpty()) {
            for (String line : wordWrap(accountLabel, maxHeaderPx)) {
                graphics.text(font, line, hx, hy, TEXT_MUTED, false);
                hy += lineHeight + 1;
            }
        }

        if (isCloud() && cloudRepoBox != null && cloudRepoBox.isVisible()) {
            graphics.text(font, "Repo", centerLeftX(L) - 0, L.repoRowY - 10, TEXT_MUTED, false);
        }

        trTop = headerBandBottom + 4;
        graphics.text(font, "Chat", trLeft + 2, trTop + 2, ACCENT, false);
        int afterChatLabel = trTop + CHAT_LABEL_ROW;
        if (reviewBannerVisible) {
            reviewStripTop = afterChatLabel;
            reviewStripBottom = afterChatLabel + REVIEW_STRIP_HEIGHT;
            transcriptInnerTop = reviewStripBottom;
        } else {
            transcriptInnerTop = afterChatLabel;
        }

        int wrapW = trRight - trLeft - 4;
        int innerH = trBottom - transcriptInnerTop;
        int contentH = measureTranscriptContentHeight(wrapW);
        transcriptMaxScroll = Math.max(0, contentH - innerH);
        transcriptScroll = Math.min(Math.max(0, transcriptScroll), transcriptMaxScroll);

        if (reviewBannerVisible) {
            int rsTop = reviewStripTop;
            reviewStripBottom = rsTop + REVIEW_STRIP_HEIGHT;
            graphics.fill(trLeft, rsTop, trRight, rsTop + 1, ACCENT);
            graphics.fill(trLeft, rsTop + 1, trRight, reviewStripBottom, 0xE8182436);
            int badge = Math.max(1, reviewBadgeCount);
            String badgeStr = badge > 99 ? "99+" : String.valueOf(badge);
            int bx0 = trLeft + 6;
            int bx1 = bx0 + 22;
            int by0 = rsTop + 6;
            graphics.fill(bx0, by0, bx1, by0 + 18, REVIEW_BADGE_BG);
            int bxPad = badgeStr.length() > 2 ? 2 : badgeStr.length() > 1 ? 5 : 8;
            graphics.text(font, badgeStr, bx0 + bxPad, by0 + 5, TEXT_MAIN, false);
            int textX = bx1 + 8;
            int btnH = 18;
            int btnY = rsTop + 6;
            reviewHitDismissRight = trRight - 8;
            reviewHitDismissLeft = reviewHitDismissRight - 58;
            reviewHitJumpRight = reviewHitDismissLeft - 6;
            reviewHitJumpLeft = reviewHitJumpRight - 52;
            String reviewTitle = "Run finished — review transcript (or diff in Cursor)";
            int titleRoom = Math.max(0, reviewHitJumpLeft - textX - 4);
            int titleChars = Math.max(16, titleRoom / 6);
            if (reviewTitle.length() > titleChars) {
                reviewTitle = reviewTitle.substring(0, Math.max(12, titleChars - 1)) + "…";
            }
            graphics.text(font, reviewTitle, textX, rsTop + 9, TEXT_MAIN, false);
            graphics.fill(reviewHitJumpLeft, btnY, reviewHitJumpRight, btnY + btnH, 0xFF2A3548);
            graphics.text(font, "Latest", reviewHitJumpLeft + 8, btnY + 5, ACCENT, false);
            graphics.fill(reviewHitDismissLeft, btnY, reviewHitDismissRight, btnY + btnH, 0xFF2A3548);
            graphics.text(font, "Dismiss", reviewHitDismissLeft + 6, btnY + 5, TEXT_MUTED, false);
        }

        graphics.enableScissor(trLeft, transcriptInnerTop, trRight, trBottom);
        int y = transcriptInnerTop - transcriptScroll;
        for (String line : transcript) {
            for (String w : wordWrap(line, wrapW)) {
                graphics.text(font, w, trLeft + 2, y, TEXT_MAIN, false);
                y += font.lineHeight + 1;
            }
        }
        if (!streamBuf.isEmpty()) {
            for (String w : wordWrap("§b… §7" + streamBuf, wrapW)) {
                graphics.text(font, w, trLeft + 2, y, TEXT_MAIN, false);
                y += font.lineHeight + 1;
            }
        }
        if (!thinkingLine.isEmpty()) {
            graphics.text(font, "§8~ " + thinkingLine, trLeft + 2, y, TEXT_MUTED, false);
        }
        graphics.disableScissor();

        graphics.text(font, "Status", xR0 + 8, y0 + 6, ACCENT, false);
        int ry = y0 + 22;
        graphics.text(font, "Run: §7" + shorten(lastRunId), xR0 + 8, ry, TEXT_MAIN, false);
        ry += 12;
        graphics.text(font, "Agent: §7" + shorten(cloudAgentId), xR0 + 8, ry, TEXT_MAIN, false);
        ry += 12;
        graphics.text(font, "Flow: §7" + runStatus, xR0 + 8, ry, TEXT_MAIN, false);
        ry += 12;
        if (isCloud() && selectedAgent() != null) {
            AgentItem sa = selectedAgent();
            graphics.text(font, "Repository:", xR0 + 8, ry, TEXT_MUTED, false);
            ry += 10;
            graphics.text(font, shorten(sa.repository, 22), xR0 + 8, ry, TEXT_MAIN, false);
            ry += 12;
            String refShow = !profileRefDisplay.isEmpty() ? profileRefDisplay : "—";
            String brShow = !profileBranchDisplay.isEmpty() ? profileBranchDisplay : "—";
            graphics.text(
                    font,
                    "Ref: §7" + shorten(refShow, 18),
                    xR0 + 8,
                    ry,
                    TEXT_MUTED,
                    false);
            ry += 12;
            graphics.text(
                    font,
                    "Branch: §7" + shorten(brShow, 18),
                    xR0 + 8,
                    ry,
                    TEXT_MUTED,
                    false);
            ry += 12;
        }
        for (String t : toolLines) {
            graphics.text(font, "· " + shorten(t, 18), xR0 + 8, ry, TEXT_MUTED, false);
            ry += 10;
            if (ry > y1 - 12) break;
        }
        ry = y0 + 100;
        graphics.text(font, "Artifacts", xR0 + 8, ry, ACCENT, false);
        ry += 10;
        for (String a : artifactLines) {
            graphics.text(font, shorten(a, 22), xR0 + 8, ry, TEXT_MUTED, false);
            ry += 9;
        }

        graphics.fill(xL1 + 4, y1, xR0 - 4, height, 0xFF0A0A0A);
        graphics.text(font, "Composer", xL1 + 12, y1 + 6, TEXT_MUTED, false);

        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    private int centerLeftX(Layout L) {
        return L.pad + L.leftW + 4;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (setupMode) {
            return super.keyPressed(event);
        }
        if (event.key() == GLFW.GLFW_KEY_TAB
                && (event.modifiers() & GLFW.GLFW_MOD_SHIFT) != 0) {
            planMode = !planMode;
            if (planChip != null) {
                planChip.setMessage(Component.literal(planModeChipButtonLabel()));
            }
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean released) {
        if (!setupMode && e.button() == 0 && !released) {
            double mouseX = e.x();
            double mouseY = e.y();
            if (reviewBannerVisible
                    && mouseY >= reviewStripTop
                    && mouseY <= reviewStripBottom
                    && mouseX >= trLeft
                    && mouseX <= trRight) {
                if (mouseX >= reviewHitDismissLeft && mouseX <= reviewHitDismissRight) {
                    clearReviewBanner();
                    return true;
                }
                if (mouseX >= reviewHitJumpLeft && mouseX <= reviewHitJumpRight) {
                    transcriptScroll = transcriptMaxScroll;
                    return true;
                }
                return true;
            }
            if (mouseX >= agentColLeft
                    && mouseX <= agentColRight
                    && mouseY >= agentListTop
                    && mouseY <= agentListBottom
                    && isCloud()) {
                int y = (int) mouseY;
                int ly = agentListTop;
                for (int i = 0; i < agents.size(); i++) {
                    int rowH = lineHeight * 2 + 2;
                    if (y >= ly && y < ly + rowH) {
                        selectedAgentIndex = i;
                        var a = selectedAgent();
                        if (a != null) {
                            profileRefDisplay = "";
                            profileBranchDisplay = "";
                            cloudAgentId = a.id;
                            // Default composer target repo to this row; getAgent overwrites with profile when it arrives.
                            if (cloudRepoBox != null && !a.repository.isEmpty()) {
                                cloudRepoBox.setValue(a.repository);
                                CursorcraftConfig.INSTANCE.cloudRepo = a.repository;
                            }
                            if (cloudRefBox != null) {
                                cloudRefBox.setValue("main");
                                CursorcraftConfig.INSTANCE.cloudRef = "main";
                            }
                            CursorcraftConfig.save();
                            socket.sendGetConversation(a.id);
                            socket.sendGetArtifacts(a.id);
                            socket.sendGetAgent(a.id);
                        }
                        return true;
                    }
                    ly += rowH + 1;
                }
            }
        }
        return super.mouseClicked(e, released);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double deltaX, double deltaY) {
        if (setupMode) return false;
        if (mouseX >= trLeft
                && mouseX <= trRight
                && mouseY >= transcriptInnerTop
                && mouseY <= trBottom) {
            transcriptScroll -= (int) (deltaY * 14);
            transcriptScroll = Math.min(Math.max(0, transcriptScroll), transcriptMaxScroll);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, deltaX, deltaY);
    }

    @Override
    public void removed() {
        socket.close();
        super.removed();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static String shorten(String s) {
        return shorten(s, 14);
    }

    private static String shorten(String s, int max) {
        if (s == null || s.isEmpty()) return "—";
        return s.length() > max ? s.substring(0, max - 1) + "…" : s;
    }

    private List<String> wordWrap(String line, int maxPx) {
        List<String> out = new ArrayList<>();
        if (line == null || line.isEmpty()) {
            out.add("");
            return out;
        }
        int maxChars = Math.max(8, maxPx / 6);
        int i = 0;
        while (i < line.length()) {
            int end = Math.min(line.length(), i + maxChars);
            out.add(line.substring(i, end));
            i = end;
        }
        return out;
    }

    private int centerHeaderMaxPx(Layout L) {
        int xL1 = L.pad + L.leftW;
        int xR0 = this.width - L.pad - L.rightW;
        return Math.max(48, (xR0 - 8) - (xL1 + 8));
    }

    private int lineBlockHeight(String s, int maxPx) {
        return wordWrap(s, maxPx).size() * (lineHeight + 1);
    }

    private int measureCenterHeaderTextOnlyHeight(int maxPx) {
        int h = 0;
        h += lineBlockHeight("cursorcraft", maxPx);
        h += lineBlockHeight(connectionStatus, maxPx);
        h += lineBlockHeight(getKeyStatusLine(), maxPx);
        h += lineBlockHeight(API_KEY_HINT, maxPx);
        if (!accountLabel.isEmpty()) {
            h += lineBlockHeight(accountLabel, maxPx);
        }
        return h;
    }

    private String getKeyStatusLine() {
        if (!socket.isConnected()) {
            return "API key: sidecar not connected (is it running?)";
        }
        if (!haveSeenReady) {
            return "Connection: checking sidecar…";
        }
        if (apiKeyStatusLine.isEmpty()) {
            return sidecarKeyConfigured ? "API key: OK (sidecar)" : "API key: not set";
        }
        return apiKeyStatusLine;
    }
}
