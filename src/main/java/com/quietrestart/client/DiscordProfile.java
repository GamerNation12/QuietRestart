package com.quietrestart.client;

import com.quietrestart.QuietRestart;
import com.sun.jna.Pointer;
import net.minecraft.SharedConstants;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Shows the game on the player's Discord profile, and how many are playing. Never which server they are on. */
@Mod.EventBusSubscriber(modid = QuietRestart.MOD_ID, value = Dist.CLIENT)
final class DiscordProfile {
    private static final String ICON = "https://raw.githubusercontent.com/GamerNation12/QuietRestart/main/src/main/resources/logo.png";
    private static final long AGAIN_MS = 60_000L;
    private static final int PLAYING = 0, DESKTOP = 1;
    private static final long STARTED = System.currentTimeMillis();

    /** What the profile says now, or "" when it has to be sent again. */
    private static String shown = "";
    private static long notBefore = 0L;

    private DiscordProfile() {}

    /** After logging in, as Discord forgets it then, and when the setting changes. */
    static void refresh() {
        shown = "";
        notBefore = 0L;
    }

    private static String where() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.getConnection() == null) return "In the menu";
        int players = mc.getConnection().getOnlinePlayers().size();
        if (mc.hasSingleplayerServer()) return players > 1 ? "In their own world - " + players + " players" : "In their own world";
        return "On a server" + (players < 1 ? "" : players == 1 ? " - 1 player online" : " - " + players + " players online");
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ClientTickEvent event) {
        DiscordSdk sdk = DiscordDms.sdk();
        if (event.phase != TickEvent.Phase.END || sdk == null || Util.getMillis() < notBefore) return;
        if (DiscordDms.state != DiscordDms.State.CONNECTED) return;
        String party = DiscordCall.party();
        String where = where(), now = GuiStyle.gameIcon || !party.isEmpty() ? where + party : "off";
        if (now.equals(shown)) return;
        shown = now;
        notBefore = Util.getMillis() + 10_000L; // Discord only takes a few changes a minute
        if (now.equals("off")) {
            sdk.call("Client_ClearRichPresence", sdk.client);
            return;
        }
        Pointer activity = sdk.handle(), assets = sdk.handle(), times = sdk.handle();
        sdk.call("Activity_Init", activity);
        sdk.call("Activity_SetType", activity, PLAYING);
        sdk.call("Activity_SetName", activity, sdk.text("Minecraft " + SharedConstants.getCurrentVersion().getName()));
        sdk.call("Activity_SetDetails", activity, sdk.pointerTo("With QuietRestart"));
        sdk.call("Activity_SetState", activity, sdk.pointerTo(where));
        sdk.call("ActivityAssets_Init", assets);
        sdk.call("ActivityAssets_SetLargeImage", assets, sdk.pointerTo(ICON));
        sdk.call("ActivityAssets_SetLargeText", assets, sdk.pointerTo("QuietRestart"));
        sdk.call("Activity_SetAssets", activity, assets);
        sdk.call("ActivityTimestamps_Init", times);
        sdk.call("ActivityTimestamps_SetStart", times, STARTED);
        sdk.call("Activity_SetTimestamps", activity, times);
        if (!party.isEmpty()) { // an invite takes these from the profile; strangers can't see the secret
            Pointer group = sdk.handle(), secrets = sdk.handle();
            sdk.call("ActivityParty_Init", group);
            sdk.call("ActivityParty_SetId", group, sdk.text(Integer.toHexString(party.hashCode())));
            sdk.call("ActivityParty_SetCurrentSize", group, 1);
            sdk.call("ActivityParty_SetMaxSize", group, 2);
            sdk.call("ActivityParty_SetPrivacy", group, 0);
            sdk.call("Activity_SetParty", activity, group);
            sdk.call("ActivitySecrets_Init", secrets);
            sdk.call("ActivitySecrets_SetJoin", secrets, sdk.text(party));
            sdk.call("Activity_SetSecrets", activity, secrets);
            sdk.call("Activity_SetSupportedPlatforms", activity, DESKTOP);
            sdk.call("ActivitySecrets_Drop", secrets);
            sdk.call("ActivityParty_Drop", group);
        }
        sdk.call("Client_UpdateRichPresence", sdk.client, activity, sdk.once((DiscordSdk.Done) (r, u) -> {
            if (!party.isEmpty() && party.equals(DiscordCall.party())) DiscordCall.onProfile(sdk.worked(r), sdk.worked(r) ? "" : sdk.problem(r));
            if (sdk.worked(r)) return;
            DiscordDms.problem = "The game icon didn't work: " + sdk.problem(r);
            shown = "";
            notBefore = Util.getMillis() + AGAIN_MS;
        }), null, null);
        sdk.call("ActivityTimestamps_Drop", times);
        sdk.call("ActivityAssets_Drop", assets);
        sdk.call("Activity_Drop", activity);
    }
}
