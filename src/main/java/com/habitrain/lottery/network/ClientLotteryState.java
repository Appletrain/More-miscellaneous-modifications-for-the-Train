package com.habitrain.lottery.network;

import java.util.Map;

/**
 * Top-level client-side lottery &amp; admin state snapshot ({@code N-01}).
 *
 * <p>Contains pure data fields with zero client-only class references so common/server tests and
 * shared network helpers can inspect or reset state safely.
 */
public final class ClientLotteryState {
    public static boolean op;
    public static PlayerAdminModels.PlayerListSnapshot playerList = new PlayerAdminModels.PlayerListSnapshot();
    public static int playerListPage;
    public static int playerListTotalPages = 1;
    public static int playerListTotalMatched;
    public static String playerListQuery = "";
    public static int playerListVersion;
    public static String lastBackupJson = "";
    public static int lastBackupVersion;
    public static String lastAdminMessage = "";
    /** Mailbox list JSON from last {@code MailboxPages.Snapshot} / {@link MailboxListS2C}. */
    public static String mailboxJson = "";
    public static int mailboxVersion;
    public static int mailboxOffset;
    public static int mailboxNext = -1;
    public static int mailboxTotal;
    public static int mailboxUnclaimed = -1;
    public static int greenApples;
    /** Servers predating the policy packet always allow card use. */
    public static boolean cardUseEnabled = true;
    /** Card-use menu state from {@link CardUseMenuS2C}. */
    public static String cardUseMenuQuestKey = "";
    public static int cardUseRemainingUses;
    public static int cardUseRemainingSelfUses;
    public static int cardUseCooldownMatches;
    public static Map<String, Integer> cardBalances = Map.of();
    public static int cardInventoryVersion;
    public static String cardUseCandidatesJson = "";
    public static int cardUseMenuVersion;

    private ClientLotteryState() {
    }

    public static void resetAll() {
        op = false;
        playerList = new PlayerAdminModels.PlayerListSnapshot();
        playerListPage = 0;
        playerListTotalPages = 1;
        playerListTotalMatched = 0;
        playerListQuery = "";
        playerListVersion++;
        lastBackupJson = "";
        lastBackupVersion++;
        lastAdminMessage = "";
        mailboxJson = "";
        mailboxOffset = 0;
        mailboxNext = -1;
        mailboxTotal = 0;
        mailboxUnclaimed = -1;
        mailboxVersion++;
        greenApples = 0;
        cardUseEnabled = true;
        cardUseMenuQuestKey = "";
        cardUseRemainingUses = 0;
        cardUseRemainingSelfUses = 0;
        cardUseCooldownMatches = 0;
        cardBalances = Map.of();
        cardInventoryVersion++;
        cardUseCandidatesJson = "";
        cardUseMenuVersion++;
        ClientLoginState.reset();
    }
}
