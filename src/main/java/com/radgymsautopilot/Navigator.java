package com.radgymsautopilot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Client-side walker used inside a gym instance. Does a small 2D A* over loaded column
 * surfaces, then drives the player with the vanilla movement key bindings (no teleports).
 */
public final class Navigator {
    private static final int SEARCH_RADIUS = 48;
    private static final int MAX_ITERATIONS = 40_000;

    private final Minecraft mc;
    private final ArrayDeque<BlockPos> path = new ArrayDeque<>();
    private BlockPos target;
    private int stuckTicks;
    private Vec3 lastPos;
    private int lastPosCheck;

    public Navigator(Minecraft mc) {
        this.mc = mc;
    }

    public void setTarget(BlockPos target) {
        if (target == null) {
            stop();
            return;
        }
        if (!target.equals(this.target)) {
            this.target = target;
            this.path.clear();
            this.stuckTicks = 0;
        }
    }

    /** Moves toward the target. Returns true when close enough to interact. */
    public boolean tick() {
        LocalPlayer player = mc.player;
        if (player == null || target == null) {
            releaseKeys();
            return false;
        }

        double dx = (target.getX() + 0.5) - player.getX();
        double dz = (target.getZ() + 0.5) - player.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);

        if (horizontal <= 1.6) {
            releaseKeys();
            return true;
        }

        if (path.isEmpty()) {
            computePath(player, target);
        }

        if (!path.isEmpty()) {
            BlockPos next = path.peek();
            if (next != null) {
                double ndx = (next.getX() + 0.5) - player.getX();
                double ndz = (next.getZ() + 0.5) - player.getZ();
                if (Math.sqrt(ndx * ndx + ndz * ndz) < 0.45) {
                    path.poll();
                }
            }
        }

        if (!path.isEmpty()) {
            driveTo(player, new Vec3(path.peek().getX() + 0.5, path.peek().getY(), path.peek().getZ() + 0.5));
        } else {
            driveTo(player, new Vec3(target.getX() + 0.5, player.getY(), target.getZ() + 0.5));
        }

        detectStuck(player);
        return false;
    }

    private void driveTo(LocalPlayer player, Vec3 dest) {
        double dx = dest.x - player.getX();
        double dy = dest.y - player.getY();
        double dz = dest.z - player.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);

        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        player.setYRot(yaw);
        player.setXRot((float) Math.toDegrees(Math.atan2(-dy, horizontal)));

        mc.options.keyUp.setDown(true);
        if (dy > 0.35 || (stuckTicks > 20)) {
            mc.options.keyJump.setDown(true);
        }
    }

    private void detectStuck(LocalPlayer player) {
        lastPosCheck++;
        if (lastPosCheck >= 5) {
            Vec3 pos = player.position();
            if (lastPos != null) {
                double moved = pos.subtract(lastPos).horizontalDistanceSqr();
                if (moved < 0.0009) {
                    stuckTicks += 5;
                } else {
                    stuckTicks = 0;
                }
            }
            lastPos = pos;
            lastPosCheck = 0;
        }

        // Long stuck: force a re-plan from current position.
        if (stuckTicks > 40) {
            path.clear();
            stuckTicks = 0;
        }
    }

    private void computePath(LocalPlayer player, BlockPos goal) {
        path.clear();
        Level level = player.level();
        if (level == null) return;

        int goalH = surfaceHeight(level, goal.getX(), goal.getZ(), player.getBlockY() + 3);
        int startH = surfaceHeight(level, player.getBlockX(), player.getBlockZ(), player.getBlockY() + 3);
        if (goalH == Integer.MIN_VALUE || startH == Integer.MIN_VALUE) return;

        Node start = new Node(player.getBlockX(), player.getBlockZ(), startH);
        Node goalNode = new Node(goal.getX(), goal.getZ(), goalH);

        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(n -> n.f));
        Map<Long, Node> all = new HashMap<>();
        Set<Long> closed = new HashSet<>();

        start.g = 0;
        start.f = heuristic(start, goalNode);
        open.add(start);
        all.put(key(start.x, start.z), start);

        int iterations = 0;
        while (!open.isEmpty() && iterations++ < MAX_ITERATIONS) {
            Node cur = open.poll();
            if (cur == null) break;
            long ck = key(cur.x, cur.z);
            if (closed.contains(ck)) continue;
            closed.add(ck);

            if (cur.x == goalNode.x && cur.z == goalNode.z) {
                reconstruct(start, cur);
                return;
            }

            for (int[] dir : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int nx = cur.x + dir[0];
                int nz = cur.z + dir[1];
                long nk = key(nx, nz);
                if (closed.contains(nk)) continue;

                int nh = surfaceHeight(level, nx, nz, player.getBlockY() + 3);
                if (nh == Integer.MIN_VALUE) continue;
                // Step up at most 1 block, allow any safe drop.
                if (nh - cur.h > 1.25) continue;

                double stepCost = 1.0 + Math.max(0, nh - cur.h) * 0.8;
                double ng = cur.g + stepCost;
                Node neighbor = all.get(nk);
                if (neighbor == null) {
                    neighbor = new Node(nx, nz, nh);
                    neighbor.g = ng;
                    neighbor.f = ng + heuristic(neighbor, goalNode);
                    neighbor.parent = cur;
                    all.put(nk, neighbor);
                    open.add(neighbor);
                } else if (ng < neighbor.g) {
                    neighbor.g = ng;
                    neighbor.f = ng + heuristic(neighbor, goalNode);
                    neighbor.parent = cur;
                }
            }
        }
    }

    private void reconstruct(Node start, Node goal) {
        List<BlockPos> reversed = new ArrayList<>();
        Node n = goal;
        while (n != null && !(n.x == start.x && n.z == start.z)) {
            reversed.add(new BlockPos(n.x, n.h, n.z));
            n = n.parent;
        }
        for (int i = reversed.size() - 1; i >= 0; i--) {
            path.addLast(reversed.get(i));
        }
    }

    private double heuristic(Node a, Node b) {
        return Math.abs(a.x - b.x) + Math.abs(a.z - b.z) + Math.abs(a.h - b.h);
    }

    private int surfaceHeight(Level level, int x, int z, int startY) {
        int minY = level.getMinBuildHeight();
        for (int y = startY; y >= minY; y--) {
            BlockPos pos = new BlockPos(x, y, z);
            if (!isPassable(level, pos)
                    && isPassable(level, pos.above())
                    && isPassable(level, pos.above(2))) {
                return y + 1;
            }
        }
        return Integer.MIN_VALUE;
    }

    private boolean isPassable(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return state.getCollisionShape(level, pos).isEmpty();
    }

    public void stop() {
        releaseKeys();
        path.clear();
        target = null;
        stuckTicks = 0;
    }

    private void releaseKeys() {
        KeyMapping up = mc.options.keyUp;
        KeyMapping down = mc.options.keyDown;
        KeyMapping left = mc.options.keyLeft;
        KeyMapping right = mc.options.keyRight;
        KeyMapping jump = mc.options.keyJump;
        if (up != null) up.setDown(false);
        if (down != null) down.setDown(false);
        if (left != null) left.setDown(false);
        if (right != null) right.setDown(false);
        if (jump != null) jump.setDown(false);
    }

    private static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xffffffffL);
    }

    private static final class Node {
        final int x;
        final int z;
        final int h;
        double g;
        double f;
        Node parent;

        Node(int x, int z, int h) {
            this.x = x;
            this.z = z;
            this.h = h;
        }
    }
}
