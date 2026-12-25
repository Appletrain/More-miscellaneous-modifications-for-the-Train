package com.habitrain.lottery.client;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.habitrain.lottery.HabiLotteryMod;
import com.habitrain.lottery.client.gui.CardGuiGameState;
import com.habitrain.lottery.client.gui.DailyTaskScreen;
import com.habitrain.lottery.client.gui.MailComposeScreen;
import com.habitrain.lottery.client.gui.WarehouseScreen;
import com.habitrain.lottery.daily.DailyTaskSnapshot;
import com.habitrain.lottery.network.AdminActionResultS2C;
import com.habitrain.lottery.network.BackupDataS2C;
import com.habitrain.lottery.network.BackupRequestC2S;
import com.habitrain.lottery.network.CardUseConfirmC2S;
import com.habitrain.lottery.network.CardUseMenuS2C;
import com.habitrain.lottery.network.CardUsePolicyS2C;
import com.habitrain.lottery.network.ChunkedJsonTransfer;
import com.habitrain.lottery.network.ClientLoginState;
import com.habitrain.lottery.network.ClientLotteryState;
import com.habitrain.lottery.network.DailyTaskBoardS2C;
import com.habitrain.lottery.network.DailyTaskClaimC2S;
import com.habitrain.lottery.network.DailyTaskRequestC2S;
import com.habitrain.lottery.network.LoginStateS2C;
import com.habitrain.lottery.network.MailboxClaimC2S;
import com.habitrain.lottery.network.MailboxListS2C;
import com.habitrain.lottery.network.MailboxPages;
import com.habitrain.lottery.network.MailboxRequestC2S;
import com.habitrain.lottery.network.OpStatusS2C;
import com.habitrain.lottery.network.OpenMailComposeS2C;
import com.habitrain.lottery.network.OpenMailboxS2C;
import com.habitrain.lottery.network.PlayerAdminModels;
import com.habitrain.lottery.network.PlayerCardModifyC2S;
import com.habitrain.lottery.network.PlayerGreenApplesModifyC2S;
import com.habitrain.lottery.network.PlayerListRequestC2S;
import com.habitrain.lottery.network.PlayerListS2C;
import com.habitrain.lottery.network.WarehouseNetwork;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Client-only networking ({@code N-01}, {@code B-10}, {@code I-10}, {@code I-22}, {@code N-02}).
 */
@Environment(EnvType.CLIENT)
public final class LotteryClientNetwork {
    private static final Gson GSON = new Gson();
    private static final int MAX_QUERY_CHARS = 64;

    private static final AtomicBoolean REGISTERED = new AtomicBoolean(false);

    private record PlayerListMeta(int page, int totalPages, int totalMatched) {
    }

    private static final ChunkedJsonTransfer.Assembler<PlayerListMeta> PLAYER_LIST_TRANSFER =
            ChunkedJsonTransfer.newClientS2CAssembler();

    private LotteryClientNetwork() {
    }

    /** Idempotent client receiver registration. */
    public static void ensureRegistered() {
        if (REGISTERED.compareAndSet(false, true)) {
            try {
                registerCommonReceivers();
                HabiLotteryMod.LOGGER.debug("habitrain_lottery client receivers registered");
            } catch (Throwable t) {
                REGISTERED.set(false);
                HabiLotteryMod.LOGGER.warn("Client receiver registration failed, will retry: {}", t.toString());
            }
        }
    }

    /** Resets all client-side caches on world/server disconnect and join ({@code B-23.1}). */
    public static void resetAllClientCaches() {
        PLAYER_LIST_TRANSFER.reset();
        CrateClientNetwork.resetAssemblers();
        DailyTaskAdminClient.resetAssembler();
        DailyShopClient.resetAssembler();
        ClientLotteryState.resetAll();
        CardGuiGameState.invalidate();
        SelfSelectAdminClient.reset();
    }

    private static void runOnClientThread(Minecraft client, Runnable action) {
        if (client == null || client.isSameThread()) {
            action.run();
        } else {
            client.execute(action);
        }
    }

    private static void registerCommonReceivers() {
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> runOnClientThread(client, LotteryClientNetwork::resetAllClientCaches));
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> runOnClientThread(client, LotteryClientNetwork::resetAllClientCaches));

        ClientPlayNetworking.registerGlobalReceiver(MailboxPages.Snapshot.TYPE,
                (payload, context) -> context.client().execute(() -> {
                    ClientLotteryState.mailboxJson = payload.json();
                    ClientLotteryState.mailboxOffset = payload.offset();
                    ClientLotteryState.mailboxNext = payload.next();
                    ClientLotteryState.mailboxTotal = payload.total();
                    ClientLotteryState.mailboxUnclaimed = payload.unclaimed();
                    ClientLotteryState.mailboxVersion++;
                }));
        ClientPlayNetworking.registerGlobalReceiver(DailyTaskBoardS2C.TYPE, (payload, context) ->
                context.client().execute(() -> {
                    try {
                        DailyTaskSnapshot board = GSON.fromJson(payload.json(), DailyTaskSnapshot.class);
                        if (board == null) return;
                        ClientLotteryState.greenApples = board.greenApples();
                        ClientLoginState.resetZoneId = board.effectiveResetZoneId();
                        Minecraft mc = context.client();
                        if (mc.screen instanceof DailyTaskScreen screen) {
                            screen.applySnapshot(board);
                        } else if (payload.open()) {
                            mc.setScreen(new DailyTaskScreen(mc.screen, board));
                        }
                    } catch (RuntimeException error) {
                        HabiLotteryMod.LOGGER.warn("Failed applying daily task board", error);
                    }
                }));
        ClientPlayNetworking.registerGlobalReceiver(OpStatusS2C.TYPE, (payload, context) -> {
            context.client().execute(() -> {
                ClientLotteryState.op = payload.op();
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(PlayerListS2C.TYPE, (payload, context) -> {
            context.client().execute(() -> {
                var complete = PLAYER_LIST_TRANSFER.accept(
                        payload.json(),
                        payload.transferId(),
                        payload.chunkIndex(),
                        payload.chunkCount(),
                        new PlayerListMeta(
                                Math.max(0, payload.page()),
                                Math.max(1, payload.totalPages()),
                                Math.max(0, payload.totalMatched())));
                if (complete == null) return;
                try {
                    PlayerAdminModels.PlayerListSnapshot snap =
                            GSON.fromJson(complete.json(), PlayerAdminModels.PlayerListSnapshot.class);
                    int page = complete.metadata().page();
                    int totalPages = complete.metadata().totalPages();
                    int totalMatched = complete.metadata().totalMatched();
                    if (snap != null && snap.players != null) {
                        snap.page = page;
                        snap.totalPages = totalPages;
                        snap.totalMatched = totalMatched;
                        ClientLotteryState.playerList = snap;
                    }
                    ClientLotteryState.playerListPage = page;
                    ClientLotteryState.playerListTotalPages = totalPages;
                    ClientLotteryState.playerListTotalMatched = totalMatched;
                    ClientLotteryState.playerListVersion++;
                } catch (Throwable t) {
                    HabiLotteryMod.LOGGER.warn("Failed parsing player list: {}", t.toString());
                }
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(BackupDataS2C.TYPE, (payload, context) -> {
            HabiLotteryMod.LOGGER.debug("Ignoring legacy BackupDataS2C ({} chars)",
                    payload.json() == null ? 0 : payload.json().length());
        });
        ClientPlayNetworking.registerGlobalReceiver(AdminActionResultS2C.TYPE, (payload, context) -> {
            context.client().execute(() -> {
                ClientLotteryState.lastAdminMessage = payload.toComponent().getString();
                if (payload.refreshPlayers() && ClientLotteryState.op) {
                    clientRequestPlayerList(
                            ClientLotteryState.playerListQuery,
                            ClientLotteryState.playerListPage,
                            PlayerListRequestC2S.DEFAULT_PAGE_SIZE);
                }
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(LoginStateS2C.TYPE, (payload, context) -> {
            context.client().execute(() -> {
                ClientLoginState.epochDay = payload.epochDay();
                ClientLoginState.year = payload.year();
                ClientLoginState.month = payload.month();
                ClientLoginState.dayOfMonth = payload.dayOfMonth();
                ClientLoginState.streak = payload.streak();
                ClientLoginState.loginDaysMask = payload.loginDaysMask();
                ClientLoginState.resetZoneId =
                        payload.resetZoneId() == null || payload.resetZoneId().isBlank() ? "UTC" : payload.resetZoneId();
                ClientLoginState.hasData = true;
                ClientLoginState.version++;
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(OpenMailComposeS2C.TYPE, (payload, context) -> {
            context.client().execute(() -> {
                Minecraft mc = Minecraft.getInstance();
                mc.setScreen(new MailComposeScreen(mc.screen));
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(OpenMailboxS2C.TYPE, (payload, context) -> {
            context.client().execute(() -> {
                Minecraft mc = Minecraft.getInstance();
                if (mc.screen instanceof DailyTaskScreen screen) {
                    screen.openMailTab();
                } else {
                    mc.setScreen(DailyTaskScreen.mailbox(mc.screen));
                }
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(MailboxListS2C.TYPE, (payload, context) -> {
            context.client().execute(() -> {
                ClientLotteryState.mailboxJson =
                        payload.json() == null ? "" : payload.json();
                ClientLotteryState.mailboxVersion++;
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(WarehouseNetwork.Snapshot.TYPE,
                (payload, context) -> context.client().execute(() -> {
                    if (context.client().screen instanceof WarehouseScreen screen)
                        screen.receive(payload);
                }));
        ClientPlayNetworking.registerGlobalReceiver(CardUsePolicyS2C.TYPE, (payload, context) -> {
            var connection = context.player().connection;
            context.client().execute(() -> {
                if (context.client().getConnection() != connection || !connection.getConnection().isConnected()) return;
                ClientLotteryState.cardUseEnabled = payload.enabled();
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(CardUseMenuS2C.TYPE, (payload, context) -> {
            context.client().execute(() -> {
                ClientLotteryState.cardUseRemainingUses = payload.remainingUses();
                ClientLotteryState.cardUseRemainingSelfUses = payload.remainingSelfUses();
                ClientLotteryState.cardUseCooldownMatches = Math.max(0, payload.cooldownMatches());
                Map<String, Integer> balances = GSON.fromJson(payload.balancesJson(),
                        new TypeToken<Map<String, Integer>>() { }.getType());
                ClientLotteryState.cardBalances = balances == null ? Map.of() : balances;
                ClientLotteryState.cardInventoryVersion++;
                if ("inventory".equals(payload.questKey())) return;
                ClientLotteryState.cardUseMenuQuestKey =
                        payload.questKey() == null ? "" : payload.questKey();
                ClientLotteryState.cardUseRemainingUses = payload.remainingUses();
                ClientLotteryState.cardUseCandidatesJson =
                        payload.candidatesJson() == null ? "" : payload.candidatesJson();
                ClientLotteryState.cardUseMenuVersion++;
                Minecraft mc = Minecraft.getInstance();
                if (mc.player != null && mc.screen instanceof WarehouseScreen screen)
                    screen.receiveCardMenu(payload);
            });
        });
    }

    private static String sanitizeQuery(String query) {
        if (query == null) {
            return "";
        }
        String trimmed = query.trim();
        return trimmed.length() <= MAX_QUERY_CHARS ? trimmed : trimmed.substring(0, MAX_QUERY_CHARS);
    }

    private static int clampPageSize(int pageSize, int defaultSize, int maxSize) {
        if (pageSize <= 0) {
            return defaultSize;
        }
        return Math.min(maxSize, pageSize);
    }

    public static boolean canSendPlay() {
        try {
            return ClientPlayNetworking.canSend(PlayerListRequestC2S.TYPE);
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean clientRequestDailyTasks() {
        if (!ClientPlayNetworking.canSend(DailyTaskRequestC2S.TYPE)) return false;
        ClientPlayNetworking.send(DailyTaskRequestC2S.INSTANCE);
        return true;
    }

    public static boolean clientClaimDailyTask(String taskId) {
        if (taskId == null || !ClientPlayNetworking.canSend(DailyTaskClaimC2S.TYPE)) return false;
        ClientPlayNetworking.send(new DailyTaskClaimC2S(taskId));
        return true;
    }

    public static boolean clientRequestPlayerList() {
        return clientRequestPlayerList(
                ClientLotteryState.playerListQuery,
                ClientLotteryState.playerListPage,
                PlayerListRequestC2S.DEFAULT_PAGE_SIZE);
    }

    public static boolean clientRequestPlayerList(String query, int page, int pageSize) {
        if (!canSendPlay()) {
            return false;
        }
        try {
            String q = sanitizeQuery(query);
            int p = Math.max(0, page);
            int ps = clampPageSize(
                    pageSize,
                    PlayerListRequestC2S.DEFAULT_PAGE_SIZE,
                    PlayerListRequestC2S.MAX_PAGE_SIZE);
            ClientLotteryState.playerListQuery = q;
            ClientPlayNetworking.send(new PlayerListRequestC2S(q, p, ps));
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean clientModifyGreenApples(String mode, String targetUuid, int value) {
        if (!canSendPlay()) {
            return false;
        }
        try {
            ClientPlayNetworking.send(new PlayerGreenApplesModifyC2S(
                    mode, targetUuid == null ? "" : targetUuid, value));
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean clientModifyPlayerCard(
            String targetUuid,
            String questKey,
            String operation,
            int value
    ) {
        if (!canSendPlay()) {
            return false;
        }
        try {
            ClientPlayNetworking.send(new PlayerCardModifyC2S(
                    targetUuid == null ? "" : targetUuid,
                    questKey == null ? "" : questKey,
                    operation == null ? "" : operation,
                    value));
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean clientRequestBackup() {
        if (!canSendPlay()) {
            return false;
        }
        try {
            ClientPlayNetworking.send(BackupRequestC2S.INSTANCE);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean clientRequestMailboxPage(int offset) {
        if (!ClientPlayNetworking.canSend(MailboxPages.Request.TYPE)) return false;
        ClientPlayNetworking.send(new MailboxPages.Request(Math.max(0, offset)));
        return true;
    }

    public static boolean clientRequestMailbox() {
        if (clientRequestMailboxPage(ClientLotteryState.mailboxOffset)) return true;
        if (!canSendPlay()) {
            return false;
        }
        try {
            ClientPlayNetworking.send(MailboxRequestC2S.INSTANCE);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean clientClaimMail(String mailId) {
        if (!canSendPlay()) {
            return false;
        }
        try {
            ClientPlayNetworking.send(new MailboxClaimC2S(mailId == null ? "" : mailId));
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean clientCardUseConfirm(String questKey, String mode, String roleId) {
        if (!canSendPlay()) {
            return false;
        }
        try {
            ClientPlayNetworking.send(new CardUseConfirmC2S(
                    questKey == null ? "" : questKey,
                    mode == null ? "" : mode,
                    roleId == null ? "" : roleId));
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
