package ru.capri.server;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerConfigEntry;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import ru.capri.network.CapriActionPayload;

import java.util.List;
import java.util.Locale;

/**
 * Server half of CapriLab.
 *
 * The demonstration's unauthorised mode is guarded to local single-player
 * without LAN sharing, or a dedicated server explicitly bound to loopback.
 */
public final class CapriLabMod implements ModInitializer {
    @Override
    public void onInitialize() {
        CapriLabConfig.load();

        // C2S payload codecs must be registered before the server receiver.
        PayloadTypeRegistry.playC2S().register(
                CapriActionPayload.ID,
                CapriActionPayload.CODEC
        );

        // Register on the logical server; this also supports an integrated
        // single-player server running inside the physical client process.
        ServerLifecycleEvents.SERVER_STARTING.register(server ->
                ServerPlayNetworking.registerGlobalReceiver(
                        CapriActionPayload.ID,
                        (payload, context) ->
                                handleAction(context.server(), context.player(), payload.action())
                )
        );

        System.out.println("[CapriLab] Registered payload type: " + CapriActionPayload.ID.id());
    }

    private static void handleAction(MinecraftServer server, ServerPlayerEntity sender, int action) {
        if (!CapriLabConfig.isEnabled()) {
            reply(sender, "Lab is disabled in config/capri-lab.properties.");
            return;
        }

        if (!isLocalLabServer(server)) {
            reply(sender, "Blocked: CapriLab actions are only enabled on a local loopback lab server.");
            return;
        }

        if (action == CapriActionPayload.ACTION_STATUS) {
            int players = server.getPlayerManager().getCurrentPlayerCount();
            reply(sender, "Status: mode=" + CapriLabConfig.getMode()
                    + ", players=" + players
                    + ", local_guard=PASS"
                    + ", channel=" + CapriActionPayload.ID.id());
            return;
        }

        if (action != CapriActionPayload.ACTION_KILL_ALL_TEST) {
            reply(sender, "Rejected unknown action code: " + action);
            return;
        }

        if (CapriLabConfig.getMode() == CapriLabConfig.Mode.SECURE && !isOperator(server, sender)) {
            reply(sender, "SECURE mode: rejected. This action requires operator permission.");
            return;
        }

        // Demonstration of a server trusting a client request. This branch is
        // reachable only after the mandatory local-server guard above passes.
        List<ServerPlayerEntity> onlinePlayers =
                List.copyOf(server.getPlayerManager().getPlayerList());

        if (onlinePlayers.isEmpty()) {
            reply(sender, "No players are online.");
            return;
        }

        for (ServerPlayerEntity target : onlinePlayers) {
            target.kill((ServerWorld) target.getWorld());
        }

        reply(sender, "CapriLab accepted the test payload. Affected players: "
                + onlinePlayers.size() + ". Mode: " + CapriLabConfig.getMode());
    }

    private static boolean isOperator(MinecraftServer server, ServerPlayerEntity player) {
        PlayerConfigEntry profile = new PlayerConfigEntry(
                player.getUuid(),
                player.getName().getString()
        );
        return server.getPlayerManager().isOperator(profile);
    }

    private static boolean isLocalLabServer(MinecraftServer server) {
        // An integrated server is accepted only when it is not exposed to LAN
        // and only the local player is connected.
        if (!server.isDedicated()) {
            return server.isSingleplayer()
                    && !server.isRemote()
                    && server.getPlayerManager().getCurrentPlayerCount() == 1;
        }

        // A dedicated server must explicitly bind to loopback. Empty server-ip
        // (all interfaces) is deliberately refused.
        String bindAddress = server.getServerIp();
        if (bindAddress == null) {
            return false;
        }

        String normalized = bindAddress.trim().toLowerCase(Locale.ROOT);
        return normalized.equals("127.0.0.1")
                || normalized.equals("localhost")
                || normalized.equals("::1")
                || normalized.equals("[::1]");
    }

    private static void reply(ServerPlayerEntity player, String message) {
        player.sendMessage(Text.literal("[CapriLab] " + message), false);
    }
}
