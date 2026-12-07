package ru.capri.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import ru.capri.network.CapriActionPayload;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;

/** Client-side command surface for CapriLab. */
public final class CapriClient implements ClientModInitializer {
    private static final long CONFIRMATION_WINDOW_MS = 15_000L;
    private static long killAllConfirmationExpiresAt;

    @Override
    public void onInitializeClient() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(
                        literal("капри")
                                .then(literal("помощь").executes(context -> showHelp(context.getSource())))
                                .then(literal("скан").executes(context -> scanPlayers(context.getSource())))
                                .then(literal("каналы").executes(context -> showChannels(context.getSource())))
                                .then(literal("статус").executes(context -> sendStatus(context.getSource())))
                                .then(literal("убей")
                                        .then(literal("всех")
                                                .then(literal("игроков").executes(
                                                        context -> armKillAll(context.getSource())
                                                ))
                                        )
                                )
                                .then(literal("подтвердить").executes(
                                        context -> confirmKillAll(context.getSource())
                                ))
                                .then(literal("отмена").executes(
                                        context -> cancelKillAll(context.getSource())
                                ))
                )
        );
    }

    private static int showHelp(FabricClientCommandSource source) {
        source.sendFeedback(Text.literal("[Капри] Команды лаборатории:"));
        source.sendFeedback(Text.literal("/капри скан — список игроков, известный клиенту."));
        source.sendFeedback(Text.literal("/капри каналы — каналы C2S, объявленные сервером."));
        source.sendFeedback(Text.literal("/капри статус — отправить тестовый пакет статуса."));
        source.sendFeedback(Text.literal("/капри убей всех игроков — подготовить тестовый пакет."));
        source.sendFeedback(Text.literal("/капри подтвердить — отправить пакет в CapriLab."));
        source.sendFeedback(Text.literal("/капри отмена — отменить подтверждение."));
        source.sendFeedback(Text.literal("Действие принимает только локальный CapriLab-сервер."));
        return 1;
    }

    private static int scanPlayers(FabricClientCommandSource source) {
        ClientPlayNetworkHandler networkHandler = MinecraftClient.getInstance().getNetworkHandler();
        if (networkHandler == null) {
            source.sendFeedback(Text.literal("[Капри] Нет активного подключения."));
            return 0;
        }

        List<String> names = new ArrayList<>();
        for (PlayerListEntry entry : networkHandler.getListedPlayerListEntries()) {
            names.add(entry.getProfile().getName());
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);

        source.sendFeedback(Text.literal("[Капри] Игроков в полученном списке: " + names.size()));
        for (String name : names) {
            source.sendFeedback(Text.literal("  • " + name));
        }
        source.sendFeedback(Text.literal("[Капри] Это список, который сервер уже передал клиенту."));
        return 1;
    }

    private static int showChannels(FabricClientCommandSource source) {
        if (MinecraftClient.getInstance().getNetworkHandler() == null) {
            source.sendFeedback(Text.literal("[Капри] Сначала подключись к серверу."));
            return 0;
        }

        List<Identifier> channels = new ArrayList<>(ClientPlayNetworking.getSendable());
        channels.sort(Comparator.comparing(Identifier::toString));
        source.sendFeedback(Text.literal("[Капри] Сервер объявил C2S-каналов: " + channels.size()));
        if (channels.isEmpty()) {
            source.sendFeedback(Text.literal("  (сервер не объявил пользовательские каналы)"));
        } else {
            for (Identifier channel : channels) {
                source.sendFeedback(Text.literal("  • " + channel));
            }
        }
        return 1;
    }

    private static int sendStatus(FabricClientCommandSource source) {
        return sendPacket(
                source,
                CapriActionPayload.ACTION_STATUS,
                "Запрошен статус CapriLab."
        );
    }

    private static int armKillAll(FabricClientCommandSource source) {
        if (MinecraftClient.getInstance().getNetworkHandler() == null) {
            source.sendFeedback(Text.literal("[Капри] Сначала подключись к локальному CapriLab-серверу."));
            return 0;
        }

        killAllConfirmationExpiresAt = System.currentTimeMillis() + CONFIRMATION_WINDOW_MS;
        source.sendFeedback(Text.literal("[Капри] Подготовлен тестовый пакет KILL_ALL_TEST."));
        source.sendFeedback(Text.literal("[Капри] Введи /капри подтвердить в течение 15 секунд."));
        source.sendFeedback(Text.literal("[Капри] На обычном сервере без CapriLab пакет не обработается."));
        return 1;
    }

    private static int confirmKillAll(FabricClientCommandSource source) {
        long now = System.currentTimeMillis();
        if (killAllConfirmationExpiresAt == 0L || now > killAllConfirmationExpiresAt) {
            killAllConfirmationExpiresAt = 0L;
            source.sendFeedback(Text.literal("[Капри] Подтверждение отсутствует или истекло."));
            return 0;
        }

        killAllConfirmationExpiresAt = 0L;
        return sendPacket(
                source,
                CapriActionPayload.ACTION_KILL_ALL_TEST,
                "Отправлен кастомный пакет capri:action (KILL_ALL_TEST)."
        );
    }

    private static int cancelKillAll(FabricClientCommandSource source) {
        killAllConfirmationExpiresAt = 0L;
        source.sendFeedback(Text.literal("[Капри] Действие отменено."));
        return 1;
    }

    private static int sendPacket(FabricClientCommandSource source, int action, String successMessage) {
        if (MinecraftClient.getInstance().getNetworkHandler() == null) {
            source.sendFeedback(Text.literal("[Капри] Нет активного подключения."));
            return 0;
        }

        if (!ClientPlayNetworking.canSend(CapriActionPayload.ID)) {
            source.sendFeedback(Text.literal("[Капри] Сервер не объявил канал capri:action."));
            source.sendFeedback(Text.literal("[Капри] Установи CapriLab на локальный сервер."));
            return 0;
        }

        ClientPlayNetworking.send(new CapriActionPayload(action));
        source.sendFeedback(Text.literal("[Капри] " + successMessage));
        return 1;
    }
}
