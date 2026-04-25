package com.cursorcraft.fabric.ui;

import com.cursorcraft.fabric.CursorcraftConfig;
import com.cursorcraft.fabric.net.AgentSocket;
import com.google.gson.JsonObject;
import com.google.gson.JsonElement;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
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
    private static final int CONNECT_RESPONSE_TIMEOUT_TICKS = 20 * 20;
    private static final int CHAT_LABEL_ROW = 14;
    /** How many repos we keep at the top of the picker under "Recent". */
    private static final int REPO_MENU_RECENT_MAX = 3;
    private static final String ADD_REPOS_URL = "https://cursor.com/integrations/github";

    private static final String[] MODELS = {
        "default", "composer-2", "gpt-5.2", "claude-4-sonnet-thinking",
    };

    private final AgentSocket socket = new AgentSocket();
    private EditBox apiKeyBox;
    private EditBox promptBox;
    private Button connectBtn;
    private Button closeSettingsBtn;
    private Button planChip;
    private Button modelChip;
    private Button sendBtn;
    private Button followUpBtn;
    private Button refreshAgentsBtn;
    private Button nextPageBtn;
    /** Opens the Settings modal (API key + account status). Replaces the old center banner. */
    private Button settingsBtn;
    /** "+" next to Agents header — resets local UI state for a fresh cloud agent. */
    private Button newAgentBtn;
    /** Chip button showing the selected repo; opens the searchable popup on click. */
    private Button repoChip;
    /** Chip button showing the selected ref; opens a tiny inline edit popup. */
    private Button refChip;

    private boolean planMode = false;
    private int modelIndex = 0;
    /** setup = paste API key (when sidecar has no key). */
    private boolean setupMode = false;
    /** True while waiting for keyOk/error after sending setApiKey. */
    private boolean keyVerificationPending = false;
    /** Keep latest submitted key in field while waiting. */
    private String lastSubmittedApiKey = "";
    private boolean sidecarKeyConfigured = false;

    private final List<String> transcript = new ArrayList<>();
    private final StringBuilder streamBuf = new StringBuilder();
    private String thinkingLine = "";
    /** In-flight AI activity (thinking + tool calls + code-gen progress) rendered inline in the chat. */
    private final List<String> activityLines = new ArrayList<>();
    private static final int ACTIVITY_MAX = 24;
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
    private String agentsNextCursor = "";
    /** Fields from GET /v0/agents/{id} — see https://cursor.com/docs/cloud-agent/api/endpoints#agent-status */
    private String agentProfileName = "";
    private String agentProfileStatus = "";
    private String agentProfileSummary = "";
    private String agentProfileCreatedAt = "";
    private String agentProfileTargetUrl = "";
    private String agentProfilePrUrl = "";
    private boolean haveSeenReady;
    private boolean sentInitialPing;
    private boolean connectResponseArmed;
    private int connectResponseTicksLeft = -1;

    private final List<AgentItem> agents = new ArrayList<>();
    private final List<RepoItem> repositories = new ArrayList<>();
    private int selectedAgentIndex = -1;
    /** Docs rate-limit: /v0/repositories is 1/min/user. Gate client-side so ↻ spam can't trip it. */
    private long lastRepoRequestMs = 0L;
    private static final long REPO_REQUEST_MIN_INTERVAL_MS = 60_000L;

    private int trLeft, trTop, trRight, trBottom;
    private int transcriptInnerTop;
    private int transcriptMaxScroll;
    private int agentColLeft, agentColRight, agentListTop, agentListBottom;
    private int lineHeight = 9;

    private int leftScroll = 0;
    private int leftMaxScroll = 0;
    private int rightScroll = 0;
    private int rightMaxScroll = 0;
    private int rightPaneLeft, rightPaneRight, rightPaneTop, rightPaneBottom;
    private int rightInnerTop;
    /** Hit regions for the "Review on GitHub" and "Open in Cursor" buttons on the right pane. */
    private int prBtnL, prBtnR, prBtnT, prBtnB;
    private int cursorBtnL, cursorBtnR, cursorBtnT, cursorBtnB;
    /** Row mapping for left-pane hit testing — rebuilt each frame after rendering. */
    private final List<LeftRow> leftRows = new ArrayList<>();

    // --- Repo picker popup state ---
    private boolean repoMenuOpen;
    private String repoQuery = "";
    private EditBox repoSearchBox;
    private int repoMenuL, repoMenuR, repoMenuT, repoMenuB;
    private int repoMenuScroll;
    private int repoMenuMaxScroll;
    /** Hit rows painted for the open repo menu — (y0, y1, url). `null` url = header / no-op. */
    private final List<RepoMenuRow> repoMenuRows = new ArrayList<>();
    /** Action footer rows in the repo menu. */
    private int repoMenuRefreshT, repoMenuRefreshB;
    private int repoMenuAddT, repoMenuAddB;
    /** Most-recently selected repo urls (MRU) used for persisted ordering. */
    private final java.util.Deque<String> repoRecent = new java.util.ArrayDeque<>();

    // --- Ref picker popup state ---
    private boolean refMenuOpen;
    private EditBox refEditBox;
    private Button refMainBtn;
    private Button refOkBtn;
    private int refMenuL, refMenuR, refMenuT, refMenuB;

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
        loadRepoRecent();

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
        int cy = this.height / 2 - 70;

        if (!keyVerificationPending && !sidecarKeyConfigured) {
            connectionStatus = "Enter your Cursor API key (stored only in the sidecar on this PC).";
        }
        apiKeyBox = new EditBox(font, cx, cy + 10, w, 18, Component.literal("API key"));
        apiKeyBox.setMaxLength(512);
        apiKeyBox.setHint(Component.literal("Cursor API key"));
        if (!lastSubmittedApiKey.isEmpty()) {
            apiKeyBox.setValue(lastSubmittedApiKey);
        }

        int halfW = sidecarKeyConfigured ? (w - 6) / 2 : w;
        connectBtn = Button.builder(Component.literal("Connect"), b -> doConnect())
                .bounds(cx, cy + 36, halfW, 20)
                .build();
        connectBtn.active = socket.isConnected() && !keyVerificationPending;

        if (sidecarKeyConfigured) {
            closeSettingsBtn = Button.builder(Component.literal("Close"), b -> {
                        setupMode = false;
                        keyVerificationPending = false;
                        lastSubmittedApiKey = "";
                        init();
                    })
                    .bounds(cx + halfW + 6, cy + 36, w - halfW - 6, 20)
                    .build();
            closeSettingsBtn.active = sidecarKeyConfigured;
        } else {
            closeSettingsBtn = null;
        }

        addRenderableWidget(apiKeyBox);
        addRenderableWidget(connectBtn);
        if (closeSettingsBtn != null) addRenderableWidget(closeSettingsBtn);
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
        lastSubmittedApiKey = k;
        connectionStatus = "Sending to sidecar…";
        if (!socket.sendSetApiKey(k)) {
            keyVerificationPending = false;
            cancelConnectResponseTimer();
            connectionStatus =
                    "Not connected to sidecar (message not sent). Check Bun/sidecar on "
                            + CursorcraftConfig.INSTANCE.host
                            + ":"
                            + CursorcraftConfig.INSTANCE.port
                            + ".";
            return;
        }
        keyVerificationPending = true;
        startConnectResponseTimer();
        if (connectBtn != null) connectBtn.active = false;
    }

    private void startConnectResponseTimer() {
        connectResponseArmed = true;
        connectResponseTicksLeft = CONNECT_RESPONSE_TIMEOUT_TICKS;
    }

    private void cancelConnectResponseTimer() {
        connectResponseArmed = false;
        connectResponseTicksLeft = -1;
    }

    private void onConnectResponseTimeout() {
        if (!connectResponseArmed) return;
        cancelConnectResponseTimer();
        if (!isStillOpen() || !setupMode) return;
        keyVerificationPending = false;
        sidecarKeyConfigured = false;
        apiKeyStatusLine = "API key: not set";
        accountLabel = "";
        connectionStatus =
                "No sidecar reply after 20s. Check sidecar log and retry ("
                        + CursorcraftConfig.INSTANCE.host
                        + ":"
                        + CursorcraftConfig.INSTANCE.port
                        + ").";
        init();
    }

    private void initMainWidgets() {
        Layout L = layout();
        int bottomY = L.bottomY;
        int centerLeft = L.centerLeft;
        int centerRight = L.centerRight;

        int repoChipW = Math.max(100, Math.min(180, L.centerW - 120));
        repoChip = Button.builder(Component.literal(repoChipLabel()), b -> toggleRepoMenu())
                .bounds(centerLeft + 4, L.repoRowY, repoChipW, 16)
                .build();

        int refChipW = 90;
        refChip = Button.builder(Component.literal(refChipLabel()), b -> toggleRefMenu())
                .bounds(centerLeft + 4 + repoChipW + 6, L.repoRowY, refChipW, 16)
                .build();

        int bx = centerRight - 132;
        int promptWidth = Math.max(80, bx - 8 - (centerLeft + 4));

        promptBox = new EditBox(
                font,
                centerLeft + 4,
                bottomY + 18,
                promptWidth,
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

        modelChip = Button.builder(Component.literal("..."), b -> {
                    modelIndex = (modelIndex + 1) % MODELS.length;
                    CursorcraftConfig.INSTANCE.model = MODELS[modelIndex % MODELS.length];
                    CursorcraftConfig.save();
                    b.setTooltip(Tooltip.create(Component.literal(modelTooltip())));
                })
                .bounds(bx + 60, bottomY + 16, 20, 20)
                .tooltip(Tooltip.create(Component.literal(modelTooltip())))
                .build();

        followUpBtn = Button.builder(Component.literal("+"), b -> doFollowUp())
                .bounds(bx + 84, bottomY + 16, 20, 20)
                .tooltip(Tooltip.create(Component.literal("Send follow-up while running")))
                .build();

        sendBtn = Button.builder(Component.literal(sendButtonLabel()), b -> {
                    if (isRunActive()) {
                        doStop();
                    } else {
                        doSend();
                    }
                })
                .bounds(bx + 108, bottomY + 16, 20, 20)
                .build();

        newAgentBtn = Button.builder(Component.literal("+"), b -> startNewAgent())
                .bounds(L.leftColRight - 62, L.top + 4, 14, 14)
                .tooltip(Tooltip.create(Component.literal("New agent")))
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

        int settingsW = 68;
        settingsBtn = Button.builder(Component.literal("Settings"), b -> {
                    setupMode = true;
                    init();
                })
                .bounds(centerRight - settingsW, L.top + 2, settingsW, 16)
                .build();

        addRenderableWidget(repoChip);
        addRenderableWidget(refChip);
        addRenderableWidget(promptBox);
        addRenderableWidget(planChip);
        addRenderableWidget(modelChip);
        addRenderableWidget(followUpBtn);
        addRenderableWidget(sendBtn);
        addRenderableWidget(newAgentBtn);
        addRenderableWidget(refreshAgentsBtn);
        addRenderableWidget(nextPageBtn);
        addRenderableWidget(settingsBtn);

        planChip.setMessage(Component.literal(planModeChipButtonLabel()));
        modelChip.setTooltip(Tooltip.create(Component.literal(modelTooltip())));
        refreshSendButton();
        if (sidecarKeyConfigured) {
            requestAgentsPage(null);
            requestRepositoriesIfAllowed();
            socket.sendMe();
        }
        if (socket.isConnected()) {
            sentInitialPing = true;
            socket.ping();
        } else {
            sentInitialPing = false;
        }
    }

    private void requestAgentsPage(String cursor) {
        if (!sidecarKeyConfigured) return;
        connectionStatus = "Loading agents…";
        socket.sendListAgents(25, cursor);
    }

    /** /v0/repositories is 1/user/minute per docs; throttle here so re-init / ↻ won't spam it. */
    private void requestRepositoriesIfAllowed() {
        if (!sidecarKeyConfigured) return;
        long now = System.currentTimeMillis();
        if (now - lastRepoRequestMs < REPO_REQUEST_MIN_INTERVAL_MS) return;
        lastRepoRequestMs = now;
        socket.sendListRepositories();
    }

    /** Kept as true constant — local mode was removed, cursorcraft is cloud-only. */
    private boolean isCloud() {
        return true;
    }

    private String labelModel() {
        String m = MODELS[modelIndex % MODELS.length];
        if (m.length() > 16) return m.substring(0, 14) + "…";
        return m;
    }

    /** Claude-style model picker hint: shown when hovering the "..." chip. */
    private String modelTooltip() {
        return "Model: " + MODELS[modelIndex % MODELS.length] + "\nClick to switch";
    }

    /** True while a run is streaming, thinking, or in a non-terminal status. */
    private boolean isRunActive() {
        if (streamBuf.length() > 0) return true;
        if (!thinkingLine.isEmpty()) return true;
        if (runStatus == null || runStatus.isBlank()) return false;
        String u = runStatus.toUpperCase(Locale.ROOT);
        if (u.equals("—") || u.equals("-")) return false;
        if (u.contains("DONE") || u.contains("COMPLETE")) return false;
        if (u.contains("FAIL") || u.contains("ERROR") || u.contains("ABORT")) return false;
        if (u.contains("CANCEL") || u.contains("STOPPED") || u.contains("DELETED")) return false;
        return true;
    }

    private String sendButtonLabel() {
        return isRunActive() ? "■" : "↑";
    }

    private void refreshSendButton() {
        if (sendBtn != null) {
            sendBtn.setMessage(Component.literal(sendButtonLabel()));
        }
        if (followUpBtn != null) {
            boolean canFollowUp = isRunActive() && cloudAgentId != null && !cloudAgentId.isBlank();
            followUpBtn.visible = canFollowUp;
            followUpBtn.active = canFollowUp;
        }
    }

    /** Shown on the plan chip: Plan = sendPrompt adds [Plan mode] prefix; Agent = no prefix (default). */
    private String planModeChipButtonLabel() {
        return planMode ? "Plan" : "Agent";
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
        activityLines.clear();
        clearReviewBanner();
        promptBox.setValue("");
        String tid = (isCloud() && selectedAgent() != null) ? selectedAgent().id : "";
        String cr = CursorcraftConfig.INSTANCE.cloudRepo == null
                ? ""
                : CursorcraftConfig.INSTANCE.cloudRepo;
        String cref = (CursorcraftConfig.INSTANCE.cloudRef == null
                        || CursorcraftConfig.INSTANCE.cloudRef.isEmpty())
                ? "main"
                : CursorcraftConfig.INSTANCE.cloudRef;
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
        runStatus = "running";
        notifyLocalPlayer("§eCursorcraft: agent is running...");
        refreshSendButton();
    }

    private void doFollowUp() {
        if (promptBox == null) return;
        if (cloudAgentId == null || cloudAgentId.isBlank()) return;
        String text = promptBox.getValue().trim();
        if (text.isEmpty()) return;
        transcript.add("§fYou §8· §7" + text.replace("\n", " "));
        transcript.add("");
        clearReviewBanner();
        promptBox.setValue("");
        socket.sendFollowUp(clientUuid(), cloudAgentId, text, planMode);
        transcriptScroll = 0;
        connectionStatus = "Follow-up sent…";
        notifyLocalPlayer("§eCursorcraft: agent is running...");
        refreshSendButton();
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
                if (keyVerificationPending) {
                    return;
                }
                if (o.has("apiKeyConfigured")
                        && o.get("apiKeyConfigured").getAsBoolean()) {
                    sidecarKeyConfigured = true;
                    apiKeyStatusLine = "API key: OK (sidecar)";
                    connectionStatus = "Connected (cloud)";
                    if (setupMode) {
                        setupMode = false;
                        init();
                    } else {
                        requestAgentsPage(null);
                        requestRepositoriesIfAllowed();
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
                cancelConnectResponseTimer();
                keyVerificationPending = false;
                lastSubmittedApiKey = "";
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
                agentProfileName = "";
                agentProfileStatus = "";
                agentProfileSummary = "";
                agentProfileCreatedAt = "";
                agentProfileTargetUrl = "";
                agentProfilePrUrl = "";
                if (o.has("data") && o.get("data").isJsonObject()) {
                    JsonObject d = o.getAsJsonObject("data");
                    String id = g(d, "id");
                    agentProfileName = g(d, "name");
                    agentProfileStatus = g(d, "status");
                    agentProfileSummary = g(d, "summary");
                    agentProfileCreatedAt = g(d, "createdAt");
                    if (d.has("target") && d.get("target").isJsonObject()) {
                        JsonObject t = d.getAsJsonObject("target");
                        profileBranchDisplay = g(t, "branchName");
                        agentProfileTargetUrl = g(t, "url");
                        agentProfilePrUrl = g(t, "prUrl");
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
                        if (!rUrl.isEmpty()) {
                            CursorcraftConfig.INSTANCE.cloudRepo = rUrl;
                            pushRepoRecent(rUrl);
                        }
                        String ref = g(s, "ref");
                        if (!ref.isEmpty()) {
                            CursorcraftConfig.INSTANCE.cloudRef = ref;
                        } else if (!profileBranchDisplay.isEmpty()) {
                            CursorcraftConfig.INSTANCE.cloudRef = profileBranchDisplay;
                        }
                        CursorcraftConfig.save();
                        refreshRepoRefChips();
                    }
                }
            }
            case "repositories" -> {
                repositories.clear();
                if (o.has("data") && o.get("data").isJsonObject()) {
                    JsonObject d = o.getAsJsonObject("data");
                    if (d.has("repositories") && d.get("repositories").isJsonArray()) {
                        for (JsonElement el : d.getAsJsonArray("repositories")) {
                            if (!el.isJsonObject()) continue;
                            JsonObject r = el.getAsJsonObject();
                            repositories.add(
                                    new RepoItem(
                                            g(r, "owner"),
                                            g(r, "name"),
                                            g(r, "repository")));
                        }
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
                connectionStatus = "Ready (" + agents.size() + " agents)";
            }
            case "conversation" -> {
                transcript.clear();
                activityLines.clear();
                streamBuf.setLength(0);
                thinkingLine = "";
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
            case "followUpOk" -> {
                connectionStatus = "Follow-up queued";
                runStatus = "running";
            }
            case "error" -> {
                cancelConnectResponseTimer();
                String code = o.has("code") ? o.get("code").getAsString() : "";
                if ("missing_api_key".equals(code)
                        || "invalid_key".equals(code)
                        || "bad_key".equals(code)
                        || "save_failed".equals(code)
                        || "cursor_api_timeout".equals(code)
                        || "cursor_api_network_error".equals(code)
                        || "websocket_error".equals(code)
                        || "websocket_closed".equals(code)
                        || "client_send_failed".equals(code)) {
                    keyVerificationPending = false;
                    sidecarKeyConfigured = false;
                    apiKeyStatusLine = "API key: not set";
                    accountLabel = "";
                    connectionStatus = o.has("message")
                            ? o.get("message").getAsString()
                            : "Key error";
                    setupMode = true;
                    init();
                } else {
                    if (setupMode) {
                        keyVerificationPending = false;
                        sidecarKeyConfigured = false;
                        accountLabel = "";
                        connectionStatus = o.has("message") ? o.get("message").getAsString() : "error";
                        init();
                    } else {
                        connectionStatus = o.has("message") ? o.get("message").getAsString() : "error";
                    }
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
                String name = g(o, "name");
                String status = g(o, "status");
                String args = g(o, "argsSummary");
                String side = name + " — " + status;
                toolLines.add(side);
                if (toolLines.size() > 10) toolLines.removeFirst();
                String chat = args.isEmpty()
                        ? "§e\u21B3 §f" + name + " §8· §7" + status
                        : "§e\u21B3 §f" + name + " §8· §7" + status + " §8— §7" + args;
                activityLines.add(chat);
                if (activityLines.size() > ACTIVITY_MAX) {
                    activityLines.removeFirst();
                }
                if (o.has("runId")) lastRunId = o.get("runId").getAsString();
            }
            case "status" -> {
                runStatus = o.get("status").getAsString();
                if (o.has("runId")) lastRunId = o.get("runId").getAsString();
            }
            case "done" -> {
                if (o.has("runId")) lastRunId = o.get("runId").getAsString();
                for (String line : activityLines) {
                    transcript.add(line);
                }
                activityLines.clear();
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
                notifyLocalPlayer(completionMessage(st));
            }
            default -> { }
        }
        refreshSendButton();
    }

    private static void notifyLocalPlayer(String message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.sendSystemMessage(Component.literal(message));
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

    private static String completionMessage(String status) {
        if (status == null || status.isBlank() || isReviewableCompletion(status)) {
            return "§aCursorcraft: agent finished, ready for review.";
        }
        String upper = status.toUpperCase(Locale.ROOT);
        if (upper.contains("CANCEL") || upper.contains("STOP")) {
            return "§7Cursorcraft: agent stopped.";
        }
        return "§cCursorcraft: agent ended with status " + status + ".";
    }

    private int measureTranscriptContentHeight(int maxWrapPx) {
        int y = 0;
        for (String line : transcript) {
            for (String w : wordWrap(line, maxWrapPx)) {
                y += font.lineHeight + 1;
            }
        }
        for (String line : activityLines) {
            for (String w : wordWrap(line, maxWrapPx)) {
                y += font.lineHeight + 1;
            }
        }
        if (!thinkingLine.isEmpty()) {
            for (String w : wordWrap("§8~ " + thinkingLine, maxWrapPx)) {
                y += font.lineHeight + 1;
            }
        }
        if (!streamBuf.isEmpty()) {
            for (String w : wordWrap("§b… §7" + streamBuf, maxWrapPx)) {
                y += font.lineHeight + 1;
            }
        }
        return y;
    }

    private record AgentItem(String id, String name, String status, String repository) { }

    private record RepoItem(String owner, String name, String url) {
        String label() {
            if (owner == null || owner.isEmpty()) return name == null ? url : name;
            return owner + "/" + (name == null ? "" : name);
        }
    }

    /** Describes one painted row so mouseClicked can map y -> (agentIndex or -1 for headers). */
    private record LeftRow(int y0, int y1, int agentIndex) { }

    private Layout layout() {
        int pad = Math.max(6, this.width / 100);
        int leftW = Math.max(96, (this.width * 16) / 100);
        int rightW = Math.max(112, (this.width * 21) / 100);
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
            connectBtn.active = socket.isConnected() && !keyVerificationPending;
        }
        if (connectResponseArmed) {
            connectResponseTicksLeft--;
            if (connectResponseTicksLeft <= 0) {
                onConnectResponseTimeout();
            }
        }
        if (setupMode) {
            if (socket.isConnected()) {
                if (!sentInitialPing) {
                    sentInitialPing = true;
                    socket.ping();
                }
            } else {
                sentInitialPing = false;
                if (keyVerificationPending) {
                    cancelConnectResponseTimer();
                    keyVerificationPending = false;
                    sidecarKeyConfigured = false;
                    apiKeyStatusLine = "API key: sidecar disconnected";
                    connectionStatus = "Sidecar connection dropped. Reconnect and try Connect again.";
                }
            }
        }
        if (!setupMode) {
            if (socket.isConnected() && !sentInitialPing) {
                sentInitialPing = true;
                socket.ping();
            }
            refreshSendButton();
        }
    }

    @Override
    public void extractRenderState(
            GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        if (setupMode) {
            renderSettingsModal(graphics);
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
        renderLeftPane(graphics, xL0, xL1);

        trLeft = xL1 + 6;
        trRight = xR0 - 8;
        trBottom = y1 - 8;

        graphics.text(font, "Repo", centerLeftX(L), L.repoRowY - 10, TEXT_MUTED, false);

        trTop = y0 + 4;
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
        for (String line : activityLines) {
            for (String w : wordWrap(line, wrapW)) {
                graphics.text(font, w, trLeft + 2, y, TEXT_MAIN, false);
                y += font.lineHeight + 1;
            }
        }
        if (!thinkingLine.isEmpty()) {
            for (String w : wordWrap("§8~ " + thinkingLine, wrapW)) {
                graphics.text(font, w, trLeft + 2, y, TEXT_MUTED, false);
                y += font.lineHeight + 1;
            }
        }
        if (!streamBuf.isEmpty()) {
            for (String w : wordWrap("§b… §7" + streamBuf, wrapW)) {
                graphics.text(font, w, trLeft + 2, y, TEXT_MAIN, false);
                y += font.lineHeight + 1;
            }
        }
        graphics.disableScissor();

        graphics.text(font, "Status", xR0 + 8, y0 + 6, ACCENT, false);
        rightPaneLeft = xR0;
        rightPaneRight = xR1;
        rightPaneTop = y0 + 22;
        rightPaneBottom = y1 - 4;
        rightInnerTop = rightPaneTop;
        renderRightPane(graphics, xR0, y1);

        graphics.fill(xL1 + 4, y1, xR0 - 4, height, 0xFF0A0A0A);
        graphics.text(font, "Composer", xL1 + 12, y1 + 6, TEXT_MUTED, false);

        if (repoMenuOpen) {
            renderRepoMenu(graphics);
        }
        if (refMenuOpen) {
            renderRefMenu(graphics);
        }

        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    private void renderSettingsModal(GuiGraphicsExtractor graphics) {
        graphics.fill(0, 0, width, height, 0xE0101010);
        int w = Math.min(280, this.width - 40);
        int cx = this.width / 2 - w / 2;
        int cy = this.height / 2 - 70;
        int maxW = w - 4;

        graphics.text(font, "Settings", this.width / 2 - 20, cy - 18, ACCENT, false);

        int infoTop = cy + 62;
        int iy = infoTop;
        for (String line : wordWrap(connectionStatus, maxW)) {
            graphics.text(font, line, cx + 4, iy, TEXT_MUTED, false);
            iy += lineHeight + 1;
        }
        for (String line : wordWrap(getKeyStatusLine(), maxW)) {
            graphics.text(font, line, cx + 4, iy, TEXT_MUTED, false);
            iy += lineHeight + 1;
        }
        iy += 2;
        graphics.text(
                font,
                "Saved to ~/.config/cursorcraft/apikey (sidecar).",
                cx + 4,
                iy,
                TEXT_MUTED,
                false);
        iy += lineHeight + 1;
        if (!accountLabel.isEmpty()) {
            for (String line : wordWrap(accountLabel, maxW)) {
                graphics.text(font, line, cx + 4, iy, TEXT_MUTED, false);
                iy += lineHeight + 1;
            }
        }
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
            if (repoMenuOpen) {
                if (mouseX >= repoMenuL
                        && mouseX <= repoMenuR
                        && mouseY >= repoMenuT
                        && mouseY <= repoMenuB) {
                    if (handleRepoMenuClick(mouseX, mouseY)) return true;
                } else if (repoChip == null
                        || !pointInsideWidget(mouseX, mouseY, repoChip)) {
                    closeRepoMenu();
                }
            }
            if (refMenuOpen) {
                if (mouseX >= refMenuL
                        && mouseX <= refMenuR
                        && mouseY >= refMenuT
                        && mouseY <= refMenuB) {
                    // Let child widgets (search box, buttons) handle it via super.mouseClicked.
                } else if (refChip == null
                        || !pointInsideWidget(mouseX, mouseY, refChip)) {
                    closeRefMenu();
                }
            }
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
            if (mouseX >= rightPaneLeft
                    && mouseX <= rightPaneRight
                    && prBtnT >= 0
                    && mouseY >= prBtnT
                    && mouseY <= prBtnB) {
                openExternalLink(agentProfilePrUrl);
                return true;
            }
            if (mouseX >= rightPaneLeft
                    && mouseX <= rightPaneRight
                    && cursorBtnT >= 0
                    && mouseY >= cursorBtnT
                    && mouseY <= cursorBtnB) {
                openExternalLink(agentProfileTargetUrl);
                return true;
            }
            if (mouseX >= agentColLeft
                    && mouseX <= agentColRight
                    && mouseY >= agentListTop
                    && mouseY <= agentListBottom
                    && isCloud()) {
                int y = (int) mouseY;
                for (LeftRow row : leftRows) {
                    if (y >= row.y0 && y < row.y1) {
                        selectedAgentIndex = row.agentIndex;
                        var a = selectedAgent();
                        if (a != null) {
                            profileRefDisplay = "";
                            profileBranchDisplay = "";
                            agentProfileName = a.name;
                            agentProfileStatus = a.status;
                            agentProfileSummary = "";
                            agentProfileCreatedAt = "";
                            agentProfileTargetUrl = "";
                            agentProfilePrUrl = "";
                            rightScroll = 0;
                            cloudAgentId = a.id;
                            // Default composer target repo to this row; getAgent overwrites with profile when it arrives.
                            if (!a.repository.isEmpty()) {
                                CursorcraftConfig.INSTANCE.cloudRepo = a.repository;
                                pushRepoRecent(a.repository);
                            }
                            CursorcraftConfig.INSTANCE.cloudRef = "main";
                            CursorcraftConfig.save();
                            refreshRepoRefChips();
                            socket.sendGetConversation(a.id);
                            socket.sendGetAgent(a.id);
                        }
                        return true;
                    }
                }
            }
        }
        return super.mouseClicked(e, released);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double deltaX, double deltaY) {
        if (setupMode) return false;
        if (repoMenuOpen
                && mouseX >= repoMenuL
                && mouseX <= repoMenuR
                && mouseY >= repoMenuT
                && mouseY <= repoMenuB) {
            repoMenuScroll = clamp(repoMenuScroll - (int) (deltaY * 14), 0, repoMenuMaxScroll);
            return true;
        }
        if (mouseX >= agentColLeft
                && mouseX <= agentColRight
                && mouseY >= agentListTop
                && mouseY <= agentListBottom) {
            leftScroll = clamp(leftScroll - (int) (deltaY * 14), 0, leftMaxScroll);
            return true;
        }
        if (mouseX >= rightPaneLeft
                && mouseX <= rightPaneRight
                && mouseY >= rightPaneTop
                && mouseY <= rightPaneBottom) {
            rightScroll = clamp(rightScroll - (int) (deltaY * 14), 0, rightMaxScroll);
            return true;
        }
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

    private void renderLeftPane(GuiGraphicsExtractor graphics, int xL0, int xL1) {
        leftRows.clear();

        int innerH = Math.max(0, agentListBottom - agentListTop);
        int rowH = lineHeight * 2 + 2;
        int headerH = lineHeight + 4;

        List<String> groupLabels = new ArrayList<>();
        List<List<Integer>> groupIndices = new ArrayList<>();
        java.util.Map<String, Integer> byUrl = new java.util.HashMap<>();
        if (!repositories.isEmpty()) {
            List<RepoItem> orderedRepos = orderedRepositories();
            for (int i = 0; i < orderedRepos.size(); i++) {
                RepoItem repo = orderedRepos.get(i);
                groupLabels.add(repo.label());
                groupIndices.add(new ArrayList<>());
                if (!repo.url.isEmpty()) {
                    byUrl.put(repo.url, i);
                }
            }
            List<Integer> orphans = new ArrayList<>();
            for (int i = 0; i < agents.size(); i++) {
                Integer gi = byUrl.get(agents.get(i).repository);
                if (gi != null) groupIndices.get(gi).add(i);
                else orphans.add(i);
            }
            if (!orphans.isEmpty()) {
                groupLabels.add("Other");
                groupIndices.add(orphans);
            }
        } else if (!agents.isEmpty()) {
            // No repositories list yet (rate-limited / not loaded): flat fallback.
            List<Integer> all = new ArrayList<>();
            for (int i = 0; i < agents.size(); i++) all.add(i);
            groupLabels.add("Agents");
            groupIndices.add(all);
        }

        int contentH = 0;
        for (int g = 0; g < groupLabels.size(); g++) {
            contentH += headerH;
            contentH += groupIndices.get(g).size() * (rowH + 1);
            contentH += 4;
        }
        leftMaxScroll = Math.max(0, contentH - innerH);
        leftScroll = clamp(leftScroll, 0, leftMaxScroll);

        if (groupLabels.isEmpty()) {
            graphics.text(font, "No agents (↻)", xL0 + 4, agentListTop, TEXT_MUTED, false);
            return;
        }

        boolean showScrollbar = leftMaxScroll > 0;
        int listRight = showScrollbar ? xL1 - 6 : xL1;

        graphics.enableScissor(xL0, agentListTop, xL1, agentListBottom);
        int ly = agentListTop - leftScroll;
        for (int g = 0; g < groupLabels.size(); g++) {
            String label = groupLabels.get(g);
            graphics.text(font, shorten(label, 18), xL0 + 4, ly + 2, ACCENT, false);
            ly += headerH;
            for (int idx : groupIndices.get(g)) {
                AgentItem a = agents.get(idx);
                if (idx == selectedAgentIndex) {
                    graphics.fill(xL0 + 2, ly - 1, listRight - 2, ly + rowH, SEL_BG);
                }
                graphics.text(font, shorten(a.name, 12), xL0 + 10, ly, TEXT_MAIN, false);
                graphics.text(font, a.status, xL0 + 10, ly + lineHeight, TEXT_MUTED, false);
                leftRows.add(new LeftRow(ly - 1, ly + rowH, idx));
                ly += rowH + 1;
            }
            ly += 4;
        }
        graphics.disableScissor();

        if (showScrollbar) {
            int trackL = xL1 - 4;
            int trackR = xL1 - 2;
            int trackT = agentListTop;
            int trackB = agentListBottom;
            int trackH = Math.max(1, trackB - trackT);
            graphics.fill(trackL, trackT, trackR, trackB, PANE_BORDER);
            int thumbH = Math.max(12, (int) ((long) innerH * innerH / Math.max(1, contentH)));
            thumbH = Math.min(thumbH, trackH);
            int thumbY = trackT
                    + (int) ((long) leftScroll * (trackH - thumbH)
                            / Math.max(1, leftMaxScroll));
            graphics.fill(trackL, thumbY, trackR, thumbY + thumbH, ACCENT);
        }
    }

    private void renderRightPane(GuiGraphicsExtractor graphics, int xR0, int y1) {
        int lh = lineHeight + 1;
        int btnH = 16;
        int btnGap = 4;
        int pxL = rightPaneLeft + 6;
        int pxR = rightPaneRight - 6;

        // Action strip: Review on GitHub / Open in Cursor (above scroll region, pinned)
        int actionsTop = rightInnerTop;
        int actionsBottom = actionsTop;
        boolean hasPr = !agentProfilePrUrl.isEmpty();
        boolean hasTarget = !agentProfileTargetUrl.isEmpty();
        if (hasPr || hasTarget) {
            int y = actionsTop;
            if (hasPr) {
                prBtnL = pxL;
                prBtnR = pxR;
                prBtnT = y;
                prBtnB = y + btnH;
                graphics.fill(prBtnL, prBtnT, prBtnR, prBtnB, 0xFF1F3A24);
                graphics.fill(prBtnL, prBtnT, prBtnR, prBtnT + 1, 0xFF4CAF50);
                graphics.text(font, "Review on GitHub ↗", prBtnL + 6, prBtnT + 4, 0xFFB6F0C2, false);
                y += btnH + btnGap;
            } else {
                prBtnT = prBtnB = -1;
            }
            if (hasTarget) {
                cursorBtnL = pxL;
                cursorBtnR = pxR;
                cursorBtnT = y;
                cursorBtnB = y + btnH;
                graphics.fill(cursorBtnL, cursorBtnT, cursorBtnR, cursorBtnB, 0xFF1E2A45);
                graphics.fill(cursorBtnL, cursorBtnT, cursorBtnR, cursorBtnT + 1, ACCENT);
                graphics.text(font, "Open in Cursor ↗", cursorBtnL + 6, cursorBtnT + 4, 0xFFC6D6FF, false);
                y += btnH + btnGap;
            } else {
                cursorBtnT = cursorBtnB = -1;
            }
            actionsBottom = y;
        } else {
            prBtnT = prBtnB = -1;
            cursorBtnT = cursorBtnB = -1;
        }

        // Build the scrollable status lines
        List<String> lines = new ArrayList<>();
        lines.add("Run: §7" + shorten(lastRunId));
        lines.add("Agent: §7" + shorten(cloudAgentId));
        lines.add("Flow: §7" + runStatus);
        if (isCloud() && selectedAgent() != null) {
            AgentItem sa = selectedAgent();
            lines.add("");
            String name = !agentProfileName.isEmpty() ? agentProfileName : sa.name;
            lines.add("§fName:");
            int wrapChars = Math.max(12, (pxR - pxL - 8) / 6);
            for (String w : wrapByChars(name, wrapChars)) {
                lines.add("§7" + w);
            }
            String status = !agentProfileStatus.isEmpty() ? agentProfileStatus : sa.status;
            lines.add("§8Status: " + colorForStatus(status) + status);
            if (!agentProfileCreatedAt.isEmpty()) {
                lines.add("§8Created: §7" + shorten(agentProfileCreatedAt, 20));
            }
            lines.add("");
            lines.add("§8Repository:");
            lines.add("§7" + shorten(sa.repository, 28));
            String refShow = !profileRefDisplay.isEmpty() ? profileRefDisplay : "—";
            String brShow = !profileBranchDisplay.isEmpty() ? profileBranchDisplay : "—";
            lines.add("§8Ref: §7" + shorten(refShow, 24));
            lines.add("§8Branch: §7" + shorten(brShow, 24));
            if (!agentProfileSummary.isEmpty()) {
                lines.add("");
                lines.add("§fSummary:");
                for (String w : wrapByChars(agentProfileSummary, wrapChars)) {
                    lines.add("§7" + w);
                }
            }
        }
        if (!toolLines.isEmpty()) {
            lines.add("");
            lines.add("§8Tools");
            for (String t : toolLines) {
                lines.add("§8· " + shorten(t, 26));
            }
        }

        int contentTop = actionsBottom == actionsTop ? rightInnerTop : actionsBottom + 4;
        int innerH = Math.max(0, rightPaneBottom - contentTop);
        int contentH = lines.size() * lh;
        rightMaxScroll = Math.max(0, contentH - innerH);
        rightScroll = clamp(rightScroll, 0, rightMaxScroll);

        graphics.enableScissor(rightPaneLeft, contentTop, rightPaneRight, rightPaneBottom);
        int y = contentTop - rightScroll;
        for (String ln : lines) {
            graphics.text(font, ln, xR0 + 8, y, TEXT_MAIN, false);
            y += lh;
        }
        graphics.disableScissor();
    }

    /** Per Minecraft's own chat formatting: color a few common Cursor agent statuses. */
    private static String colorForStatus(String status) {
        if (status == null) return "§7";
        String u = status.toUpperCase(Locale.ROOT);
        if (u.contains("FINISH") || u.contains("DONE") || u.contains("COMPLETE")) return "§a";
        if (u.contains("RUN") || u.contains("CREAT")) return "§e";
        if (u.contains("FAIL") || u.contains("ERROR") || u.contains("EXPIRE")) return "§c";
        if (u.contains("CANCEL") || u.contains("STOP")) return "§8";
        return "§7";
    }

    private List<String> wrapByChars(String s, int maxChars) {
        List<String> out = new ArrayList<>();
        if (s == null || s.isEmpty()) return out;
        String text = s.replace("\n", " ").trim();
        int i = 0;
        while (i < text.length()) {
            int end = Math.min(text.length(), i + maxChars);
            if (end < text.length()) {
                int sp = text.lastIndexOf(' ', end);
                if (sp > i + maxChars / 2) end = sp;
            }
            out.add(text.substring(i, end).trim());
            i = end;
            while (i < text.length() && text.charAt(i) == ' ') i++;
        }
        return out;
    }

    /** Opens a URL in the user's default browser after a Mojang-style confirmation screen. */
    private void openExternalLink(String url) {
        if (url == null || url.isEmpty()) return;
        try {
            URI uri = new URI(url);
            ConfirmLinkScreen.confirmLinkNow(this, uri);
        } catch (URISyntaxException ignored) {
            // Silently ignore malformed URLs from the API.
        }
    }

    private static int clamp(int v, int lo, int hi) {
        if (hi < lo) return lo;
        return Math.max(lo, Math.min(hi, v));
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
        int wrapWidth = Math.max(8, maxPx);
        String[] paragraphs = line.split("\n", -1);
        for (String paragraph : paragraphs) {
            if (paragraph.isEmpty()) {
                out.add("");
                continue;
            }
            String remaining = paragraph;
            while (!remaining.isEmpty()) {
                if (font.width(remaining) <= wrapWidth) {
                    out.add(remaining);
                    break;
                }

                int breakAt = findWrapBreak(remaining, wrapWidth);
                String chunk = remaining.substring(0, breakAt);
                String visibleChunk = stripTrailingWhitespace(chunk);
                if (visibleChunk.isEmpty()) {
                    visibleChunk = chunk;
                }
                out.add(visibleChunk);

                String activeFormatting = extractActiveFormatting(chunk);
                String next = stripLeadingWhitespacePreserveFormatting(remaining.substring(breakAt));
                remaining = next.isEmpty() ? "" : activeFormatting + next;
            }
        }
        return out;
    }

    private int findWrapBreak(String line, int maxPx) {
        StringBuilder candidate = new StringBuilder();
        int lastWhitespaceBreak = -1;
        int i = 0;
        while (i < line.length()) {
            char ch = line.charAt(i);
            if (ch == '§' && i + 1 < line.length()) {
                candidate.append(ch).append(line.charAt(i + 1));
                i += 2;
                continue;
            }

            candidate.append(ch);
            i++;
            if (Character.isWhitespace(ch)) {
                lastWhitespaceBreak = candidate.length();
            }
            if (font.width(candidate.toString()) > maxPx) {
                if (lastWhitespaceBreak > 0) {
                    return lastWhitespaceBreak;
                }
                return candidate.length();
            }
        }
        return Math.max(1, candidate.length());
    }

    private static String stripLeadingWhitespacePreserveFormatting(String line) {
        if (line == null || line.isEmpty()) return "";
        StringBuilder formatting = new StringBuilder();
        int i = 0;
        while (i < line.length()) {
            char ch = line.charAt(i);
            if (ch == '§' && i + 1 < line.length()) {
                formatting.append(ch).append(line.charAt(i + 1));
                i += 2;
                continue;
            }
            if (!Character.isWhitespace(ch)) {
                break;
            }
            i++;
        }
        return formatting + line.substring(i);
    }

    private static String stripTrailingWhitespace(String line) {
        int end = line.length();
        while (end > 0 && Character.isWhitespace(line.charAt(end - 1))) {
            end--;
        }
        return line.substring(0, end);
    }

    private static String extractActiveFormatting(String line) {
        StringBuilder active = new StringBuilder();
        for (int i = 0; i + 1 < line.length(); i++) {
            if (line.charAt(i) != '§') {
                continue;
            }
            char code = Character.toLowerCase(line.charAt(i + 1));
            if (isColorCode(code)) {
                active.setLength(0);
                active.append('§').append(code);
            } else if (code == 'r') {
                active.setLength(0);
            } else if (isFormatCode(code) && active.indexOf("§" + String.valueOf(code)) < 0) {
                active.append('§').append(code);
            }
            i++;
        }
        return active.toString();
    }

    private static boolean isColorCode(char code) {
        return (code >= '0' && code <= '9') || (code >= 'a' && code <= 'f');
    }

    private static boolean isFormatCode(char code) {
        return code >= 'k' && code <= 'o';
    }

    private String getKeyStatusLine() {
        if (keyVerificationPending) {
            return "API key: waiting for sidecar response…";
        }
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

    // ---------------------------------------------------------------
    // New agent
    // ---------------------------------------------------------------

    /** Pure UI reset — first send with no targetAgentId already creates a brand-new cloud agent. */
    private void startNewAgent() {
        selectedAgentIndex = -1;
        cloudAgentId = "";
        lastRunId = "";
        transcript.clear();
        streamBuf.setLength(0);
        thinkingLine = "";
        activityLines.clear();
        runStatus = "—";
        toolLines.clear();
        agentProfileName = "";
        agentProfileStatus = "";
        agentProfileSummary = "";
        agentProfileCreatedAt = "";
        agentProfileTargetUrl = "";
        agentProfilePrUrl = "";
        profileRefDisplay = "";
        profileBranchDisplay = "";
        clearReviewBanner();
        transcriptScroll = 0;
        rightScroll = 0;
        if (promptBox != null) {
            setInitialFocus(promptBox);
        }
    }

    // ---------------------------------------------------------------
    // Repo + ref chips
    // ---------------------------------------------------------------

    private String repoChipLabel() {
        String url = CursorcraftConfig.INSTANCE.cloudRepo;
        if (url == null || url.isBlank()) return "Select repo \u25BE";
        RepoItem match = repoByUrl(url);
        String label = match != null ? match.label() : displayRepoUrl(url);
        return shorten(label, 22) + " \u25BE";
    }

    private String refChipLabel() {
        String r = CursorcraftConfig.INSTANCE.cloudRef;
        if (r == null || r.isBlank()) r = "main";
        return shorten(r, 12) + " \u25BE";
    }

    /** Refresh the chip labels after config changes. */
    private void refreshRepoRefChips() {
        if (repoChip != null) repoChip.setMessage(Component.literal(repoChipLabel()));
        if (refChip != null) refChip.setMessage(Component.literal(refChipLabel()));
    }

    private void loadRepoRecent() {
        repoRecent.clear();
        if (CursorcraftConfig.INSTANCE.recentRepos == null) {
            CursorcraftConfig.INSTANCE.recentRepos = new ArrayList<>();
            return;
        }
        for (String url : CursorcraftConfig.INSTANCE.recentRepos) {
            if (url == null || url.isBlank()) continue;
            repoRecent.remove(url);
            repoRecent.addLast(url);
        }
    }

    private void syncRepoRecentToConfig() {
        CursorcraftConfig.INSTANCE.recentRepos = new ArrayList<>();
        for (String url : repoRecent) {
            if (url == null || url.isBlank()) continue;
            CursorcraftConfig.INSTANCE.recentRepos.add(url);
        }
    }

    private java.util.Map<String, Integer> repoRankMap() {
        java.util.Map<String, Integer> out = new java.util.HashMap<>();
        int rank = 0;
        for (String url : repoRecent) {
            if (url == null || url.isBlank() || out.containsKey(url)) continue;
            out.put(url, rank++);
        }
        return out;
    }

    private List<RepoItem> orderedRepositories() {
        List<RepoItem> out = new ArrayList<>(repositories);
        java.util.Map<String, Integer> rank = repoRankMap();
        out.sort((a, b) -> {
            int ar = rank.getOrDefault(a.url, Integer.MAX_VALUE);
            int br = rank.getOrDefault(b.url, Integer.MAX_VALUE);
            if (ar != br) return Integer.compare(ar, br);
            return a.label().compareToIgnoreCase(b.label());
        });
        return out;
    }

    private RepoItem repoByUrl(String url) {
        if (url == null || url.isEmpty()) return null;
        for (RepoItem r : repositories) {
            if (url.equals(r.url)) return r;
        }
        return null;
    }

    private static String displayRepoUrl(String url) {
        if (url == null) return "";
        String u = url;
        int idx = u.indexOf("github.com/");
        if (idx >= 0) u = u.substring(idx + "github.com/".length());
        if (u.endsWith(".git")) u = u.substring(0, u.length() - 4);
        return u;
    }

    private void pushRepoRecent(String url) {
        if (url == null || url.isBlank()) return;
        repoRecent.remove(url);
        repoRecent.addFirst(url);
        syncRepoRecentToConfig();
    }

    // ---------------------------------------------------------------
    // Repo menu (searchable popup)
    // ---------------------------------------------------------------

    private void toggleRepoMenu() {
        if (repoMenuOpen) {
            closeRepoMenu();
        } else {
            openRepoMenu();
        }
    }

    private void openRepoMenu() {
        if (refMenuOpen) closeRefMenu();
        repoMenuOpen = true;
        repoQuery = "";
        repoMenuScroll = 0;

        Layout L = layout();
        int w = 260;
        int menuH = Math.min(240, L.bottomY - L.top - 20);
        repoMenuL = L.centerLeft + 4;
        repoMenuR = Math.min(this.width - 6, repoMenuL + w);
        repoMenuB = L.repoRowY - 4;
        repoMenuT = Math.max(L.top + 4, repoMenuB - menuH);

        repoSearchBox = new EditBox(
                font, repoMenuL + 6, repoMenuT + 6, (repoMenuR - repoMenuL) - 12, 16,
                Component.literal("Search repositories"));
        repoSearchBox.setHint(Component.literal("Search repositories..."));
        repoSearchBox.setMaxLength(200);
        repoSearchBox.setResponder(s -> {
            repoQuery = s == null ? "" : s;
            repoMenuScroll = 0;
        });
        addRenderableWidget(repoSearchBox);
        setInitialFocus(repoSearchBox);
    }

    private void closeRepoMenu() {
        repoMenuOpen = false;
        repoQuery = "";
        if (repoSearchBox != null) {
            removeWidget(repoSearchBox);
            repoSearchBox = null;
        }
    }

    private List<RepoItem> filteredRepos(String query) {
        List<RepoItem> out = new ArrayList<>();
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        for (RepoItem r : orderedRepositories()) {
            if (q.isEmpty()
                    || r.label().toLowerCase(Locale.ROOT).contains(q)
                    || (r.owner != null && r.owner.toLowerCase(Locale.ROOT).contains(q))
                    || (r.name != null && r.name.toLowerCase(Locale.ROOT).contains(q))) {
                out.add(r);
            }
        }
        return out;
    }

    private void renderRepoMenu(GuiGraphicsExtractor graphics) {
        graphics.fill(repoMenuL, repoMenuT, repoMenuR, repoMenuB, 0xFF181A1F);
        graphics.fill(repoMenuL, repoMenuT, repoMenuR, repoMenuT + 1, PANE_BORDER);
        graphics.fill(repoMenuL, repoMenuB - 1, repoMenuR, repoMenuB, PANE_BORDER);
        graphics.fill(repoMenuL, repoMenuT, repoMenuL + 1, repoMenuB, PANE_BORDER);
        graphics.fill(repoMenuR - 1, repoMenuT, repoMenuR, repoMenuB, PANE_BORDER);

        int searchBottom = repoMenuT + 6 + 16 + 4;

        // Footer height (2 action rows, 16px each + padding).
        int footerH = 16 * 2 + 8;
        int listTop = searchBottom + 2;
        int listBottom = repoMenuB - footerH - 4;
        int listH = Math.max(0, listBottom - listTop);

        repoMenuRows.clear();

        // Build content list.
        List<Object> items = new ArrayList<>();
        String q = repoQuery == null ? "" : repoQuery.trim();
        List<RepoItem> recent = new ArrayList<>();
        java.util.Set<String> recentUrls = new java.util.HashSet<>();
        int recentCount = 0;
        for (String url : repoRecent) {
            if (recentCount >= REPO_MENU_RECENT_MAX) break;
            RepoItem r = repoByUrl(url);
            if (r != null) {
                if (q.isEmpty()
                        || r.label().toLowerCase(Locale.ROOT).contains(q.toLowerCase(Locale.ROOT))) {
                    recent.add(r);
                    recentUrls.add(r.url);
                    recentCount++;
                }
            } else if (!url.isEmpty()) {
                String label = displayRepoUrl(url);
                if (q.isEmpty() || label.toLowerCase(Locale.ROOT).contains(q.toLowerCase(Locale.ROOT))) {
                    recent.add(new RepoItem("", label, url));
                    recentUrls.add(url);
                    recentCount++;
                }
            }
        }
        if (!recent.isEmpty()) {
            items.add("Recent");
            items.addAll(recent);
        }
        List<RepoItem> all = new ArrayList<>();
        for (RepoItem repo : filteredRepos(q)) {
            if (repo.url == null || recentUrls.contains(repo.url)) continue;
            all.add(repo);
        }
        if (!all.isEmpty()) {
            items.add("All Repositories");
            items.addAll(all);
        }
        if (items.isEmpty()) {
            items.add(q.isEmpty() ? "No repositories" : "No matches");
        }

        int rowH = 18;
        int headerRowH = lineHeight + 4;
        int contentH = 0;
        for (Object it : items) {
            contentH += (it instanceof String) ? headerRowH : rowH;
        }
        repoMenuMaxScroll = Math.max(0, contentH - listH);
        repoMenuScroll = clamp(repoMenuScroll, 0, repoMenuMaxScroll);

        graphics.enableScissor(repoMenuL + 1, listTop, repoMenuR - 1, listBottom);
        int ly = listTop - repoMenuScroll;
        String selectedUrl = CursorcraftConfig.INSTANCE.cloudRepo;
        for (Object it : items) {
            if (it instanceof String s) {
                if ("No repositories".equals(s) || "No matches".equals(s)) {
                    graphics.text(font, s, repoMenuL + 8, ly + 2, TEXT_MUTED, false);
                } else {
                    graphics.text(font, s, repoMenuL + 8, ly + 2, TEXT_MUTED, false);
                }
                ly += headerRowH;
            } else if (it instanceof RepoItem r) {
                boolean selected = r.url != null && r.url.equals(selectedUrl);
                if (selected) {
                    graphics.fill(repoMenuL + 2, ly, repoMenuR - 2, ly + rowH, SEL_BG);
                }
                graphics.text(font, shorten(r.name == null ? "" : r.name, 28),
                        repoMenuL + 8, ly + 2, TEXT_MAIN, false);
                if (r.owner != null && !r.owner.isEmpty()) {
                    graphics.text(font, shorten(r.owner, 28),
                            repoMenuL + 8, ly + 2 + (lineHeight - 2), TEXT_MUTED, false);
                }
                if (selected) {
                    graphics.text(font, "\u2713", repoMenuR - 16, ly + 4, ACCENT, false);
                }
                repoMenuRows.add(new RepoMenuRow(ly, ly + rowH, r.url));
                ly += rowH;
            }
        }
        graphics.disableScissor();

        // Footer
        int fy = repoMenuB - footerH - 2;
        graphics.fill(repoMenuL + 1, fy, repoMenuR - 1, fy + 1, PANE_BORDER);
        repoMenuRefreshT = fy + 2;
        repoMenuRefreshB = repoMenuRefreshT + 16;
        graphics.text(font, "\u21BB  Refresh repositories",
                repoMenuL + 8, repoMenuRefreshT + 4, TEXT_MAIN, false);
        repoMenuAddT = repoMenuRefreshB + 2;
        repoMenuAddB = repoMenuAddT + 16;
        graphics.text(font, "\u2197  Add repositories",
                repoMenuL + 8, repoMenuAddT + 4, TEXT_MAIN, false);
    }

    private boolean handleRepoMenuClick(double mouseX, double mouseY) {
        if (mouseY >= repoMenuRefreshT && mouseY <= repoMenuRefreshB) {
            lastRepoRequestMs = 0L;
            requestRepositoriesIfAllowed();
            return true;
        }
        if (mouseY >= repoMenuAddT && mouseY <= repoMenuAddB) {
            openExternalLink(ADD_REPOS_URL);
            return true;
        }
        for (RepoMenuRow row : repoMenuRows) {
            if (mouseY >= row.y0 && mouseY < row.y1) {
                if (row.url != null && !row.url.isEmpty()) {
                    CursorcraftConfig.INSTANCE.cloudRepo = row.url;
                    pushRepoRecent(row.url);
                    CursorcraftConfig.save();
                    refreshRepoRefChips();
                    closeRepoMenu();
                }
                return true;
            }
        }
        return true; // absorb click inside the menu regardless
    }

    private record RepoMenuRow(int y0, int y1, String url) { }

    // ---------------------------------------------------------------
    // Ref menu (compact edit popup)
    // ---------------------------------------------------------------

    private void toggleRefMenu() {
        if (refMenuOpen) {
            closeRefMenu();
        } else {
            openRefMenu();
        }
    }

    private void openRefMenu() {
        if (repoMenuOpen) closeRepoMenu();
        refMenuOpen = true;

        int w = 170;
        int h = 62;
        if (refChip == null) return;
        refMenuL = refChip.getX();
        refMenuR = Math.min(this.width - 6, refMenuL + w);
        refMenuB = refChip.getY() - 4;
        refMenuT = Math.max(4, refMenuB - h);

        String cur = CursorcraftConfig.INSTANCE.cloudRef;
        if (cur == null || cur.isEmpty()) cur = "main";

        refEditBox = new EditBox(
                font, refMenuL + 6, refMenuT + 6, (refMenuR - refMenuL) - 12, 16,
                Component.literal("ref"));
        refEditBox.setMaxLength(200);
        refEditBox.setValue(cur);

        refMainBtn = Button.builder(Component.literal("main"), b -> {
                    if (refEditBox != null) refEditBox.setValue("main");
                })
                .bounds(refMenuL + 6, refMenuT + 28, 40, 16)
                .build();

        refOkBtn = Button.builder(Component.literal("OK"), b -> commitRefMenu())
                .bounds(refMenuR - 40, refMenuT + 28, 34, 16)
                .build();

        addRenderableWidget(refEditBox);
        addRenderableWidget(refMainBtn);
        addRenderableWidget(refOkBtn);
        setInitialFocus(refEditBox);
    }

    private void commitRefMenu() {
        String v = refEditBox != null ? refEditBox.getValue().trim() : "";
        if (v.isEmpty()) v = "main";
        CursorcraftConfig.INSTANCE.cloudRef = v;
        CursorcraftConfig.save();
        refreshRepoRefChips();
        closeRefMenu();
    }

    private void closeRefMenu() {
        refMenuOpen = false;
        if (refEditBox != null) {
            removeWidget(refEditBox);
            refEditBox = null;
        }
        if (refMainBtn != null) {
            removeWidget(refMainBtn);
            refMainBtn = null;
        }
        if (refOkBtn != null) {
            removeWidget(refOkBtn);
            refOkBtn = null;
        }
    }

    private void renderRefMenu(GuiGraphicsExtractor graphics) {
        graphics.fill(refMenuL, refMenuT, refMenuR, refMenuB, 0xFF181A1F);
        graphics.fill(refMenuL, refMenuT, refMenuR, refMenuT + 1, PANE_BORDER);
        graphics.fill(refMenuL, refMenuB - 1, refMenuR, refMenuB, PANE_BORDER);
        graphics.fill(refMenuL, refMenuT, refMenuL + 1, refMenuB, PANE_BORDER);
        graphics.fill(refMenuR - 1, refMenuT, refMenuR, refMenuB, PANE_BORDER);
    }

    private static boolean pointInsideWidget(
            double mouseX, double mouseY, net.minecraft.client.gui.components.AbstractWidget w) {
        return mouseX >= w.getX()
                && mouseX <= w.getX() + w.getWidth()
                && mouseY >= w.getY()
                && mouseY <= w.getY() + w.getHeight();
    }
}
