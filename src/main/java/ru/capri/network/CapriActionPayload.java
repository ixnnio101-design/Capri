package ru.capri.network;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * Small, typed action payload used only by the local CapriLab demonstration.
 * It carries an integer action code, never arbitrary command text.
 */
public record CapriActionPayload(int action) implements CustomPayload {
    public static final int ACTION_STATUS = 0;
    public static final int ACTION_KILL_ALL_TEST = 1;

    public static final Id<CapriActionPayload> ID =
            new Id<>(Identifier.of("capri", "action"));

    public static final PacketCodec<RegistryByteBuf, CapriActionPayload> CODEC =
            PacketCodec.tuple(
                    PacketCodecs.VAR_INT,
                    CapriActionPayload::action,
                    CapriActionPayload::new
            );

    @Override
    public Id<? extends CustomPayload> getId() {
        return ID;
    }
}
