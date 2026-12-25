package com.habitrain.lottery.block;

import com.habitrain.lottery.util.FakePlayerGuards;
import com.mojang.serialization.MapCodec;
import java.util.EnumMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * 2-block-tall Christmas Gift standalone billboard (pedestal, twin steel posts, rear crossbars,
 * notched hazard-striped steel frame and artwork panel). Right-clicking either half grants the
 * {@code hat/chickenonhead} reward skin via {@link ChristmasGiftBillboardReward} and notifies the player in chat.
 */
public final class ChristmasGiftBillboardBlock extends Block {
    public static final MapCodec<ChristmasGiftBillboardBlock> CODEC =
            simpleCodec(ChristmasGiftBillboardBlock::new);
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    public static final EnumProperty<DoubleBlockHalf> HALF = BlockStateProperties.DOUBLE_BLOCK_HALF;

    /** Outline boxes authored for a north-facing front, kept within [0, 16] per block for safe collisions. */
    private static final double[][] LOWER_NORTH_BOXES = {
            {0.0, 0.0, 2.75, 16.0, 3.5, 13.25},     // lower pedestal tier
            {1.25, 3.5, 4.0, 14.75, 5.25, 12.0},    // upper pedestal tier
            {6.5, 5.25, 6.25, 9.5, 16.0, 11.5},     // front & rear steel posts
            {0.0, 9.0, 5.25, 16.0, 16.0, 10.75},    // lower panel core & lower crossbar
    };
    private static final double[][] UPPER_NORTH_BOXES = {
            {0.0, 0.0, 5.25, 16.0, 16.0, 11.5},     // upper panel core, upper crossbar & rear post
    };

    private static final Map<Direction, VoxelShape> LOWER_SHAPES = buildDirectionalShapes(LOWER_NORTH_BOXES);
    private static final Map<Direction, VoxelShape> UPPER_SHAPES = buildDirectionalShapes(UPPER_NORTH_BOXES);

    public ChristmasGiftBillboardBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(HALF, DoubleBlockHalf.LOWER));
    }

    public ChristmasGiftBillboardBlock() {
        this(BlockBehaviour.Properties.of()
                .mapColor(MapColor.METAL)
                .strength(2.0f, 6.0f)
                .sound(SoundType.METAL)
                .lightLevel(state -> 7)
                .noOcclusion()
                .pushReaction(PushReaction.BLOCK));
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, HALF);
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        BlockPos pos = ctx.getClickedPos();
        Level level = ctx.getLevel();
        if (pos.getY() >= level.getMaxBuildHeight() - 1) {
            return null;
        }
        if (!level.getBlockState(pos.above()).canBeReplaced(ctx)) {
            return null;
        }
        return defaultBlockState()
                .setValue(FACING, ctx.getHorizontalDirection().getOpposite())
                .setValue(HALF, DoubleBlockHalf.LOWER);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state,
                            @Nullable LivingEntity placer, ItemStack stack) {
        level.setBlock(pos.above(), state.setValue(HALF, DoubleBlockHalf.UPPER), Block.UPDATE_ALL);
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighborState,
                                     LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        DoubleBlockHalf half = state.getValue(HALF);
        if (direction.getAxis() == Direction.Axis.Y
                && (half == DoubleBlockHalf.LOWER) == (direction == Direction.UP)) {
            DoubleBlockHalf expectedOther = half == DoubleBlockHalf.LOWER
                    ? DoubleBlockHalf.UPPER : DoubleBlockHalf.LOWER;
            if (!neighborState.is(this)
                    || neighborState.getValue(HALF) != expectedOther
                    || neighborState.getValue(FACING) != state.getValue(FACING)) {
                return Blocks.AIR.defaultBlockState();
            }
        }
        return super.updateShape(state, direction, neighborState, level, pos, neighborPos);
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        if (state.getValue(HALF) == DoubleBlockHalf.UPPER) {
            BlockState below = level.getBlockState(pos.below());
            return below.is(this)
                    && below.getValue(HALF) == DoubleBlockHalf.LOWER
                    && below.getValue(FACING) == state.getValue(FACING);
        }
        return true;
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide && state.getValue(HALF) == DoubleBlockHalf.UPPER) {
            BlockPos belowPos = pos.below();
            BlockState belowState = level.getBlockState(belowPos);
            if (belowState.is(this) && belowState.getValue(HALF) == DoubleBlockHalf.LOWER) {
                if (!player.isCreative()) {
                    Block.dropResources(belowState, level, belowPos, null, player, player.getMainHandItem());
                }
                level.setBlock(belowPos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL | Block.UPDATE_SUPPRESS_DROPS);
                level.levelEvent(player, 2001, belowPos, Block.getId(belowState));
            }
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        Map<Direction, VoxelShape> map = state.getValue(HALF) == DoubleBlockHalf.UPPER
                ? UPPER_SHAPES : LOWER_SHAPES;
        return map.get(state.getValue(FACING));
    }

    @Override
    protected boolean isPathfindable(BlockState state, PathComputationType type) {
        return false;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        if (!(player instanceof ServerPlayer serverPlayer) || FakePlayerGuards.isFakePlayer(serverPlayer)) {
            return InteractionResult.CONSUME;
        }
        ChristmasGiftBillboardReward.Outcome outcome = ChristmasGiftBillboardReward.claim(serverPlayer);
        serverPlayer.sendSystemMessage(Component.translatable(ChristmasGiftBillboardReward.messageKey(outcome)));
        if (outcome == ChristmasGiftBillboardReward.Outcome.CLAIMED) {
            level.playSound(null, pos, SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.BLOCKS, 0.6f, 1.15f);
        }
        return InteractionResult.CONSUME;
    }

    private static Map<Direction, VoxelShape> buildDirectionalShapes(double[][] northBoxes) {
        Map<Direction, VoxelShape> out = new EnumMap<>(Direction.class);
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            VoxelShape shape = Shapes.empty();
            for (double[] box : northBoxes) {
                shape = Shapes.or(shape, rotated(box, dir));
            }
            out.put(dir, shape.optimize());
        }
        return out;
    }

    /** Same turn as the blockstate's y rotation: north 0, east 90, south 180, west 270. */
    private static VoxelShape rotated(double[] b, Direction dir) {
        double x1 = b[0], z1 = b[2], x2 = b[3], z2 = b[5];
        return switch (dir) {
            case EAST -> Block.box(16 - z2, b[1], x1, 16 - z1, b[4], x2);
            case SOUTH -> Block.box(16 - x2, b[1], 16 - z2, 16 - x1, b[4], 16 - z1);
            case WEST -> Block.box(z1, b[1], 16 - x2, z2, b[4], 16 - x1);
            default -> Block.box(x1, b[1], z1, x2, b[4], z2);
        };
    }
}
