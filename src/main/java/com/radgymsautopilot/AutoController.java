package com.radgymsautopilot;

import com.cobblemon.mod.common.api.moves.Move;
import com.cobblemon.mod.common.api.moves.MoveSet;
import com.cobblemon.mod.common.client.CobblemonClient;
import com.cobblemon.mod.common.client.battle.ClientBattle;
import com.cobblemon.mod.common.client.gui.dialogue.DialogueScreen;
import com.cobblemon.mod.common.client.gui.dialogue.widgets.DialogueOptionWidget;
import com.cobblemon.mod.common.client.storage.ClientParty;
import com.cobblemon.mod.common.entity.npc.NPCEntity;
import com.cobblemon.mod.common.net.messages.server.dialogue.InputToDialoguePacket;
import com.cobblemon.mod.common.pokemon.Pokemon;
import com.nbp.cobblemon_smartphone.actions.HealAction;
import lol.gito.radgyms.common.api.enumeration.GuiScreenCloseChoice;
import net.fabricmc.loader.api.FabricLoader;
import lol.gito.radgyms.common.client.render.gui.screen.GymEnterScreen;
import lol.gito.radgyms.common.client.render.gui.screen.GymLeaveScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.UUID;

public final class AutoController {
    private static final String GYM_DIM = "rad_gyms:gym_dim";

    private final AutoConfig config;
    private final Minecraft mc;
    private final BattleBrain brain = new BattleBrain();
    private final Navigator nav;

    private State state = State.IDLE;
    private int phaseTicks;
    private int ticks;
    private int trainerIndex;
    private int interactAttempts;
    private long lastInteractTick;
    private long lastActionMs;
    private long lastScanTick;
    private String status = "Idle";
    private NPCEntity targetNpc;
    private BlockPos exitTarget;
    private boolean healTriggered;
    private long lastHealMs;
    private int healAttempts;
    private long landWaitStartedMs;

    private Item keyItem;

    public AutoController(AutoConfig config) {
        this.config = config;
        this.mc = Minecraft.getInstance();
        this.nav = new Navigator(mc);
    }

    public void tick(Minecraft client) {
        if (client.player == null || client.level == null) return;

        if (!config.enabled) {
            if (state != State.IDLE) {
                nav.stop();
                state = State.IDLE;
            }
            return;
        }

        ticks++;
        phaseTicks++;

        switch (state) {
            case IDLE -> enter(State.WAIT_KEY);
            case WAIT_KEY -> tickWaitKey(client);
            case USE_KEY -> tickUseKey(client);
            case WAIT_ENTER_SCREEN -> tickWaitEnterScreen(client);
            case CONFIRM_ENTER -> tickConfirmEnter(client);
            case WAIT_GYM -> tickWaitGym(client);
            case TRAINER_NAV -> tickTrainerNav(client);
            case TRAINER_INTERACT -> tickTrainerInteract(client);
            case WAIT_BATTLE -> tickWaitBattle(client);
            case IN_BATTLE -> tickInBattle(client);
            case WAIT_BATTLE_END -> tickWaitBattleEnd(client);
            case HEALING -> tickHealing(client);
            case FIND_EXIT -> tickFindExit(client);
            case EXIT_NAV -> tickExitNav(client);
            case EXIT_INTERACT -> tickExitInteract(client);
            case WAIT_LEAVE_SCREEN -> tickWaitLeaveScreen(client);
            case CONFIRM_LEAVE -> tickConfirmLeave(client);
            case WAIT_RETURN -> tickWaitReturn(client);
            case DONE, ERROR -> tickDone();
        }
    }

    private void tickWaitKey(Minecraft client) {
        if (inGym(client)) {
            setStatus("Already inside a gym — finish or leave first");
            return;
        }
        if (!hasGymKeyAnywhere(client.player)) {
            setStatus("Waiting for a rad_gyms gym key in inventory…");
            return;
        }
        if (!client.player.onGround()) {
            setStatus("Waiting to land before continuing…");
            startLandWait();
            if (landWaitTimedOut()) {
                abort("Timed out waiting to land");
            }
            return;
        }
        resetLandWait();
        if (!equipKey(client.player)) {
            setStatus("Move the gym key to a hotbar slot");
            return;
        }
        enter(State.USE_KEY);
    }

    private void tickUseKey(Minecraft client) {
        if (client.screen != null) return;
        if (inGym(client.player)) return;
        if (!client.player.onGround()) {
            enter(State.WAIT_KEY);
            return;
        }

        client.gameMode.useItem(client.player, InteractionHand.MAIN_HAND);
        enter(State.WAIT_ENTER_SCREEN);
    }

    private void tickWaitEnterScreen(Minecraft client) {
        if (client.screen instanceof GymEnterScreen) {
            enter(State.CONFIRM_ENTER);
            return;
        }
        if (phaseTicks > 10 * 20) {
            // Server may have rejected the key use (party too small/fainted). Surface it.
            abort("Gym screen did not open (check party: need 3 non-fainted Pokémon)");
        }
    }

    private void tickConfirmEnter(Minecraft client) {
        if (client.screen instanceof GymEnterScreen screen) {
            int level = Math.max(screen.getMinLevel(), Math.min(screen.getMaxLevel(), config.gymLevel));
            screen.setLevel(level);
            screen.onClose(GuiScreenCloseChoice.PROCEED);
            enter(State.WAIT_GYM);
        } else {
            enter(State.WAIT_ENTER_SCREEN);
        }
    }

    private void tickWaitGym(Minecraft client) {
        if (inGym(client)) {
            if (phaseTicks > 20) {
                trainerIndex = 0;
                setStatus("Gym instance loaded — finding first trainer");
                enter(State.TRAINER_NAV);
            }
            return;
        }
        if (phaseTicks > 30 * 20) {
            abort("Timed out waiting for gym teleport");
        }
    }

    private void tickTrainerNav(Minecraft client) {
        if (!checkGymAbort(client)) return;

        targetNpc = findTrainer(client, trainerIndex);
        if (targetNpc == null) {
            if (phaseTicks > 10 * 20) abort("Trainer not found");
            return;
        }

        nav.setTarget(targetNpc.blockPosition());
        if (nav.tick()) {
            enter(State.TRAINER_INTERACT);
        }
    }

    private void tickTrainerInteract(Minecraft client) {
        if (!checkGymAbort(client)) return;

        if (handleDialogue(client)) {
            enter(State.WAIT_BATTLE);
            return;
        }

        if (targetNpc == null || targetNpc.isRemoved()) {
            enter(State.TRAINER_NAV);
            return;
        }

        double dist = client.player.distanceTo(targetNpc);
        if (dist > 3.4) {
            enter(State.TRAINER_NAV);
            return;
        }

        faceEntity(client.player, targetNpc);
        if (ticks - lastInteractTick >= 20) {
            lastInteractTick = ticks;
            interactAttempts++;
            client.gameMode.interact(client.player, targetNpc, InteractionHand.MAIN_HAND);
        }
        enter(State.WAIT_BATTLE);
    }

    private void tickWaitBattle(Minecraft client) {
        if (!checkGymAbort(client)) return;

        handleDialogue(client);

        if (battle() != null) {
            interactAttempts = 0;
            lastActionMs = System.currentTimeMillis();
            enter(State.IN_BATTLE);
            return;
        }
        if (phaseTicks > 8 * 20) {
            enter(State.TRAINER_INTERACT);
        }
    }

    private void tickInBattle(Minecraft client) {
        if (!checkGymAbort(client)) return;

        ClientBattle battle = battle();
        if (battle == null) {
            enter(State.WAIT_BATTLE_END);
            return;
        }

        if (battle.getMustChoose()) {
            long now = System.currentTimeMillis();
            if (now - lastActionMs >= randomDelayMs()) {
                brain.submit(battle);
                lastActionMs = now;
            }
        }

        if (phaseTicks > config.battleTimeoutSeconds * 20L) {
            abort("Battle timed out");
        }
    }

    private void tickWaitBattleEnd(Minecraft client) {
        if (!checkGymAbort(client)) return;

        // Small settle delay after the battle closes, then advance or heal first.
        if (phaseTicks > 20) {
            if (config.healAfterBattle) {
                healTriggered = false;
                healAttempts = 0;
                lastHealMs = 0;
                enter(State.HEALING);
            } else {
                advanceAfterBattle();
            }
        }
    }

    private void tickHealing(Minecraft client) {
        if (!checkGymAbort(client)) return;

        long now = System.currentTimeMillis();
        boolean healed = partyFullyHealed(client);

        // First heal, then re-heal every 10s until HP and PP are full
        // (handles the "will take N seconds to restore health" countdown).
        if (!healTriggered || (!healed && now - lastHealMs >= 10_000)) {
            healTriggered = true;
            lastHealMs = now;
            healAttempts++;

            if (FabricLoader.getInstance().isModLoaded("cobblemon_smartphone")) {
                HealAction.INSTANCE.onClick();
                setStatus("Healing party via phone (attempt " + healAttempts + ")…");
            } else {
                RadGymsAutoClient.LOGGER.warn("[RadGymsAuto] heal enabled but cobblemon_smartphone is not installed");
                advanceAfterBattle();
            }
            return;
        }

        if (healed) {
            setStatus("Party fully healed (HP + PP)");
            advanceAfterBattle();
            return;
        }

        if (phaseTicks > 120 * 20) {
            RadGymsAutoClient.LOGGER.warn("[RadGymsAuto] party not fully healed after {} attempts; continuing", healAttempts);
            advanceAfterBattle();
        }
    }

    private void advanceAfterBattle() {
        trainerIndex++;
        if (trainerIndex >= 3) {
            setStatus("Leader defeated — looking for the exit");
            enter(State.FIND_EXIT);
        } else {
            setStatus("Trainer " + trainerIndex + "/3 defeated");
            enter(State.TRAINER_NAV);
        }
    }

    private void tickFindExit(Minecraft client) {
        if (!checkGymAbort(client)) return;

        if (phaseTicks % 20 == 0) {
            exitTarget = findExitBlock(client);
        }
        if (exitTarget != null) {
            enter(State.EXIT_NAV);
            return;
        }
        if (phaseTicks > 30 * 20) {
            abort("Exit block not found");
        }
    }

    private void tickExitNav(Minecraft client) {
        if (!checkGymAbort(client)) return;
        if (exitTarget == null) {
            enter(State.FIND_EXIT);
            return;
        }
        nav.setTarget(exitTarget);
        if (nav.tick()) {
            enter(State.EXIT_INTERACT);
        }
    }

    private void tickExitInteract(Minecraft client) {
        if (!checkGymAbort(client)) return;
        if (exitTarget == null) {
            enter(State.FIND_EXIT);
            return;
        }

        double dist = client.player.position().distanceTo(Vec3.atCenterOf(exitTarget));
        if (dist > 4.0) {
            enter(State.EXIT_NAV);
            return;
        }

        faceBlock(client.player, exitTarget);
        if (ticks - lastInteractTick >= 20) {
            lastInteractTick = ticks;
            BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(exitTarget), Direction.UP, exitTarget, false);
            client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, hit);
        }
        enter(State.WAIT_LEAVE_SCREEN);
    }

    private void tickWaitLeaveScreen(Minecraft client) {
        if (client.screen instanceof GymLeaveScreen) {
            enter(State.CONFIRM_LEAVE);
            return;
        }
        if (phaseTicks > 8 * 20) {
            enter(State.EXIT_INTERACT);
        }
    }

    private void tickConfirmLeave(Minecraft client) {
        if (client.screen instanceof GymLeaveScreen screen) {
            screen.onClose(GuiScreenCloseChoice.PROCEED);
            enter(State.WAIT_RETURN);
        } else {
            enter(State.WAIT_LEAVE_SCREEN);
        }
    }

    private void tickWaitReturn(Minecraft client) {
        boolean backInOverworld = !inGym(client);
        if (backInOverworld) {
            if (phaseTicks > 10 && client.player.onGround()) {
                resetLandWait();
                enter(State.DONE);
                return;
            }
            if (phaseTicks > 10 && !client.player.onGround()) {
                startLandWait();
                if (landWaitTimedOut()) {
                    abort("Timed out waiting to land");
                }
            }
            return;
        }
        if (phaseTicks > 30 * 20) {
            abort("Timed out waiting to return to overworld");
        }
    }

    private void tickDone() {
        // Arrives once per completion; keep the final status visible.
    }

    private void enter(State next) {
        if (state == next) return;
        State previous = state;
        if ((previous == State.TRAINER_NAV || previous == State.EXIT_NAV) && previous != next) {
            nav.stop();
        }
        state = next;
        phaseTicks = 0;

        if (next == State.FIND_EXIT) {
            // A fresh gym instance has a new exit block. Clear the previous run's
            // position so we never path to a stale exit 256 blocks behind us.
            exitTarget = null;
        }

        if (next == State.DONE) {
            nav.stop();
            if (mc.player != null && hasGymKeyAnywhere(mc.player)) {
                setStatus("Gym completed ✔ — another gym key found, continuing");
                enter(State.WAIT_KEY);
            } else {
                setStatus("Gym completed ✔ — no gym keys left");
                config.enabled = false;
                config.save();
            }
        }
    }

    private void abort(String reason) {
        setStatus("Stopped: " + reason);
        RadGymsAutoClient.LOGGER.warn("[RadGymsAuto] {}", reason);
        nav.stop();
        config.enabled = false;
        config.save();
        state = State.ERROR;
        phaseTicks = 0;
    }

    private boolean checkGymAbort(Minecraft client) {
        if (inGym(client)) return true;
        abort("Left the gym before completing it");
        return false;
    }

    private void setStatus(String message) {
        if (!message.equals(this.status)) {
            this.status = message;
            RadGymsAutoClient.LOGGER.info("[RadGymsAuto] {}", message);
        }
        if (mc.gui != null) {
            mc.gui.setOverlayMessage(Component.literal(message), false);
        }
    }

    private boolean inGym(Minecraft client) {
        return GYM_DIM.equals(client.level.dimension().location().toString());
    }

    private boolean inGym(LocalPlayer player) {
        return GYM_DIM.equals(player.level().dimension().location().toString());
    }

    private ClientBattle battle() {
        return CobblemonClient.INSTANCE.getBattle();
    }

    private long randomDelayMs() {
        int min = config.actionDelayMinMs;
        int max = config.actionDelayMaxMs;
        if (max <= min) return min;
        return min + (long) (Math.random() * (max - min));
    }

    private void startLandWait() {
        if (landWaitStartedMs == 0) {
            landWaitStartedMs = System.currentTimeMillis();
        }
    }

    private boolean landWaitTimedOut() {
        return landWaitStartedMs != 0 && System.currentTimeMillis() - landWaitStartedMs >= 90_000;
    }

    private void resetLandWait() {
        landWaitStartedMs = 0;
    }

    /**
     * Rad Gyms trainers open a Cobblemon dialogue ("Ready to fight?" -> Proceed/Cancel)
     * before the battle actually starts. Click the first option: for the battle page that
     * is "proceed" (starts the battle), for defeated/not-allowed pages it is "close".
     */
    private boolean handleDialogue(Minecraft client) {
        if (client.screen instanceof DialogueScreen screen) {
            clickFirstDialogueOption(screen);
            return true;
        }
        return false;
    }

    private void clickFirstDialogueOption(DialogueScreen screen) {
        if (screen.getWaitingForServerUpdate()) return;
        List<DialogueOptionWidget> widgets = screen.dialogueOptionWidgets;
        if (widgets == null || widgets.isEmpty()) return;
        DialogueOptionWidget first = widgets.get(0);
        if (!first.getSelectable()) return;
        if (screen.getDialogueDTO() == null || screen.getDialogueDTO().getDialogueInput() == null) return;

        // Send the same InputToDialoguePacket the option button sends. Calling the
        // widget's own mouseClicked would break at runtime because Cobblemon ships
        // that Minecraft-overriding method under its intermediary name.
        UUID inputId = screen.getDialogueDTO().getDialogueInput().getInputId();
        String value = first.getValue();
        if (value == null) return;
        screen.sendToServer(new InputToDialoguePacket(inputId, value));
    }

    private boolean partyFullyHealed(Minecraft client) {
        ClientParty party = CobblemonClient.INSTANCE.getStorage().getParty();
        if (party == null) return true;
        for (Pokemon pokemon : party) {
            if (pokemon == null) continue;
            if (pokemon.getCurrentHealth() < pokemon.getMaxHealth()) return false;
            MoveSet moveSet = pokemon.getMoveSet();
            if (moveSet != null) {
                for (Move move : moveSet.getMoves()) {
                    if (move != null && move.getCurrentPp() < move.getMaxPp()) return false;
                }
            }
        }
        return true;
    }

    // ---- Gym key helpers ----

    private Item gymKeyItem() {
        if (keyItem == null) {
            keyItem = BuiltInRegistries.ITEM.get(ResourceLocation.parse("rad_gyms:gym_key"));
        }
        return keyItem;
    }

    private boolean hasGymKeyAnywhere(LocalPlayer player) {
        Item key = gymKeyItem();
        if (key == null) return false;
        for (int i = 0; i < player.getInventory().items.size(); i++) {
            ItemStack stack = player.getInventory().items.get(i);
            if (!stack.isEmpty() && stack.is(key)) return true;
        }
        ItemStack offhand = player.getOffhandItem();
        return !offhand.isEmpty() && offhand.is(key);
    }

    private int findKeyHotbarSlot(LocalPlayer player) {
        Item key = gymKeyItem();
        if (key == null) return -1;
        for (int i = 0; i < 9; i++) {
            ItemStack stack = player.getInventory().items.get(i);
            if (!stack.isEmpty() && stack.is(key)) return i;
        }
        return -1;
    }

    private boolean equipKey(LocalPlayer player) {
        int slot = findKeyHotbarSlot(player);
        if (slot >= 0) {
            player.getInventory().selected = slot;
            // Keep the server's selected hotbar slot in sync, otherwise the key use
            // reads the wrong item server-side.
            player.connection.send(new ServerboundSetCarriedItemPacket(slot));
            return true;
        }
        return false;
    }

    // ---- Trainer / exit helpers ----

    private NPCEntity findTrainer(Minecraft client, int index) {
        String expected = switch (index) {
            case 0 -> "trainer_junior";
            case 1 -> "trainer_senior";
            default -> "trainer_leader";
        };

        LocalPlayer player = client.player;
        AABB area = player.getBoundingBox().inflate(48, 12, 48);
        List<NPCEntity> npcs = client.level.getEntitiesOfClass(NPCEntity.class, area);

        NPCEntity best = null;
        double bestDist = Double.MAX_VALUE;
        for (NPCEntity npc : npcs) {
            if (!matchesTrainer(npc, expected)) continue;
            double d = player.distanceToSqr(npc);
            if (d < bestDist) {
                bestDist = d;
                best = npc;
            }
        }
        return best;
    }

    private boolean matchesTrainer(NPCEntity npc, String expected) {
        if (npc.getNpc() != null && npc.getNpc().getId() != null
                && npc.getNpc().getId().getPath().contains(expected)) {
            return true;
        }
        ResourceLocation id = npc.getResourceIdentifier();
        if (id != null && id.getPath().contains(expected)) return true;

        Component name = npc.getDisplayName();
        if (name != null && name.getString().toLowerCase().contains(expected.replace("trainer_", ""))) {
            return true;
        }
        return false;
    }

    private BlockPos findExitBlock(Minecraft client) {
        Item exitItem = BuiltInRegistries.ITEM.get(ResourceLocation.parse("rad_gyms:gym_exit"));
        if (exitItem == null) return null;

        // The exit item is a block item; resolve its block.
        net.minecraft.world.level.block.Block exitBlock = net.minecraft.world.level.block.Block.byItem(exitItem);
        if (exitBlock == null) return null;

        Level level = client.level;
        LocalPlayer player = client.player;
        BlockPos center = player.blockPosition();
        int r = 40;

        for (int x = -r; x <= r; x += 1) {
            for (int z = -r; z <= r; z += 1) {
                for (int y = center.getY() - 3; y <= center.getY() + 5; y++) {
                    BlockPos pos = new BlockPos(center.getX() + x, y, center.getZ() + z);
                    if (level.getBlockState(pos).is(exitBlock)) {
                        return pos;
                    }
                }
            }
        }
        return null;
    }

    private void faceEntity(LocalPlayer player, Entity entity) {
        double dx = entity.getX() - player.getX();
        double dy = (entity.getY() + entity.getEyeHeight()) - (player.getY() + player.getEyeHeight());
        double dz = entity.getZ() - player.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        player.setYRot((float) Math.toDegrees(Math.atan2(-dx, dz)));
        player.setXRot((float) Math.toDegrees(Math.atan2(-dy, horizontal)));
    }

    private void faceBlock(LocalPlayer player, BlockPos pos) {
        double dx = (pos.getX() + 0.5) - player.getX();
        double dy = (pos.getY() + 0.5) - (player.getY() + player.getEyeHeight());
        double dz = (pos.getZ() + 0.5) - player.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        player.setYRot((float) Math.toDegrees(Math.atan2(-dx, dz)));
        player.setXRot((float) Math.toDegrees(Math.atan2(-dy, horizontal)));
    }

    public String getStatus() {
        return status;
    }

    public State getState() {
        return state;
    }

    public enum State {
        IDLE, WAIT_KEY, USE_KEY, WAIT_ENTER_SCREEN, CONFIRM_ENTER, WAIT_GYM,
        TRAINER_NAV, TRAINER_INTERACT, WAIT_BATTLE, IN_BATTLE, WAIT_BATTLE_END, HEALING,
        FIND_EXIT, EXIT_NAV, EXIT_INTERACT, WAIT_LEAVE_SCREEN, CONFIRM_LEAVE,
        WAIT_RETURN, DONE, ERROR
    }
}
