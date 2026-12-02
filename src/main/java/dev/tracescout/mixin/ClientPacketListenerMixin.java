package dev.tracescout.mixin;

import dev.tracescout.BlockEvents;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket;
import net.minecraft.network.protocol.game.ClientboundBlockEventPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundLevelEventPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Sees block changes and new chunks the moment the server's packets are applied, instead of finding them by
 * rescanning chunks. It only reads what the packets already put into your world; nothing is sent or changed.
 *
 * <p>Every hook is at the end ("TAIL") of the handler: vanilla first calls each handler on the network thread, where it
 * hands the packet over to the game thread and stops early, so only the game-thread call reaches the end.
 * {@code require = 0} makes a hook that cannot find its method (for example after a Minecraft rename) skip itself
 * instead of crashing the game; the mod then falls back to rescanning, as before.
 *
 * <p>The block-event and block-destruction hooks hand the packet on as it is; its getters are found by
 * reflection once, so a renamed getter turns that one feature off instead of breaking the build. Both packets are
 * ones vanilla sends to every player near the block so their game can show it (a chest lid opening, the crack on a
 * block someone is mining).
 */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {
	@Inject(method = "handleBlockUpdate", at = @At("TAIL"), require = 0)
	private void tracescout$blockUpdate(ClientboundBlockUpdatePacket packet, CallbackInfo ci) {
		BlockEvents.block(packet.getPos(), packet.getBlockState());
	}

	@Inject(method = "handleChunkBlocksUpdate", at = @At("TAIL"), require = 0)
	private void tracescout$sectionUpdate(ClientboundSectionBlocksUpdatePacket packet, CallbackInfo ci) {
		BlockEvents.section(packet);
	}

	@Inject(method = "handleLevelEvent", at = @At("TAIL"), require = 0)
	private void tracescout$levelEvent(ClientboundLevelEventPacket packet, CallbackInfo ci) {
		BlockEvents.levelEvent(packet.getType(), packet.getPos(), packet.isGlobalEvent());
	}

	@Inject(method = "handleLevelChunkWithLight", at = @At("TAIL"), require = 0)
	private void tracescout$chunk(ClientboundLevelChunkWithLightPacket packet, CallbackInfo ci) {
		BlockEvents.chunkPacket(packet);
	}

	@Inject(method = "handleBlockEvent", at = @At("TAIL"), require = 0)
	private void tracescout$blockEvent(ClientboundBlockEventPacket packet, CallbackInfo ci) {
		BlockEvents.blockEventPacket(packet);
	}

	@Inject(method = "handleBlockDestruction", at = @At("TAIL"), require = 0)
	private void tracescout$blockDestruction(ClientboundBlockDestructionPacket packet, CallbackInfo ci) {
		BlockEvents.destructionPacket(packet);
	}

	/** A sound the server sent to everyone near it: a player hurt, a block broken. */
	@Inject(method = "handleSoundEvent", at = @At("TAIL"), require = 0)
	private void tracescout$sound(ClientboundSoundPacket packet, CallbackInfo ci) {
		BlockEvents.sound(packet);
	}
}
