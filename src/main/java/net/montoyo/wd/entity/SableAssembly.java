package net.montoyo.wd.entity;

import dev.ryanhcode.sable.api.SubLevelAssemblyHelper.AssemblyTransform;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.montoyo.wd.block.ScreenBlock;
import net.montoyo.wd.utilities.data.BlockSide;
import net.montoyo.wd.utilities.math.Vector2i;
import net.montoyo.wd.utilities.math.Vector3i;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;

/** Sable copies NBT verbatim, including WebDisplays' absolute screen references. */
public final class SableAssembly {
    private SableAssembly() {}

    private record Face(BlockPos pos, BlockSide side) {}
    private record Moved(BlockPos from, ScreenBlockEntity panel, ScreenData screen) {}

    public static void afterMove(AssemblyTransform transform, Iterable<BlockPos> blocks) {
        ServerLevel level = transform.getLevel();
        var screens = new ArrayList<Moved>();
        var peripherals = new ArrayList<AbstractPeripheralBlockEntity>();
        // Only retain WebDisplays entities. Some callers reuse a mutable BlockPos.
        for (BlockPos old : blocks) {
            BlockPos pos = transform.apply(old);
            if (!level.getBlockState(pos).hasBlockEntity()) continue;
            var entity = level.getBlockEntity(pos);
            if (entity instanceof ScreenBlockEntity panel) {
                for (int i = 0; i < panel.screenCount(); i++)
                    screens.add(new Moved(old.immutable(), panel, panel.getScreen(i)));
            } else if (entity instanceof AbstractPeripheralBlockEntity device && device.isLinked()) {
                peripherals.add(device);
            }
        }
        if (screens.isEmpty()) return;
        var targets = new HashMap<Face, Face>();
        var changed = new HashSet<ScreenBlockEntity>();
        Rotation rotation = transform.getRotation();
        for (Moved moved : screens) {
            ScreenData data = moved.screen();
            var old = new Face(moved.from(), data.side);
            var panel = moved.panel();
            changed.add(panel);
            if (rotation != Rotation.NONE) {
                if (data.side == BlockSide.TOP || data.side == BlockSide.BOTTOM) {
                    panel = rotateFlat(level, transform, moved);
                    changed.add(panel);
                } else {
                    Direction facing = Direction.from3DDataValue(data.side.ordinal());
                    data.side = BlockSide.fromInt(rotation.rotate(facing).get3DDataValue());
                }
            }
            targets.put(old, new Face(panel.getBlockPos(), data.side));
        }
        for (var panel : changed) {
            var pos = panel.getBlockPos();
            var state = level.getBlockState(pos);
            if (panel.screenCount() == 0) {
                level.removeBlockEntity(pos);
                level.setBlock(pos, state.setValue(ScreenBlock.hasTE, false), Block.UPDATE_CLIENTS);
            } else {
                panel.finishAssembly();
            }
        }
        // A link outside the moved set must keep its original address.
        for (var device : peripherals) {
            Face target = targets.get(new Face(device.getScreenPos().toBlock(), device.getScreenSide()));
            if (target != null)
                device.connect(level, device.getBlockPos(), device.getBlockState(), new Vector3i(target.pos()), target.side());
        }
    }

    // Horizontal screens always start at the south-west corner, which changes under yaw.
    private static ScreenBlockEntity rotateFlat(ServerLevel level, AssemblyTransform transform, Moved moved) {
        ScreenData data = moved.screen();
        var source = moved.panel();
        BlockPos a = source.getBlockPos();
        BlockPos b = transform.apply(moved.from().offset(data.size.x - 1, 0, 1 - data.size.y));
        BlockPos dest = new BlockPos(Math.min(a.getX(), b.getX()), a.getY(), Math.max(a.getZ(), b.getZ()));
        var state = level.getBlockState(dest);
        if (!(state.getBlock() instanceof ScreenBlock)) return source;
        if (!state.getValue(ScreenBlock.hasTE))
            level.setBlock(dest, state.setValue(ScreenBlock.hasTE, true), Block.UPDATE_CLIENTS);
        if (!(level.getBlockEntity(dest) instanceof ScreenBlockEntity panel)) return source;
        if (panel != source) {
            if (panel.getScreen(data.side) != null) return source;
            source.moveFaceTo(panel, data);
        }
        int turns = switch (transform.getRotation()) {
            case CLOCKWISE_90 -> 1;
            case COUNTERCLOCKWISE_90 -> -1;
            case CLOCKWISE_180 -> 2;
            default -> 0;
        };
        if ((turns & 1) != 0) {
            data.size = new Vector2i(data.size.y, data.size.x);
            data.resolution = new Vector2i(data.resolution.y, data.resolution.x);
        }
        if (data.side == BlockSide.TOP) turns = -turns;
        data.rotation = net.montoyo.wd.utilities.data.Rotation.values()[Math.floorMod(data.rotation.ordinal() + turns, 4)];
        return panel;
    }
}
