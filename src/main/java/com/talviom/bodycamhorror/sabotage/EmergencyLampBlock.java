package com.talviom.bodycamhorror.sabotage;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Аварийная лампа. 1.1: длинный плафон в два блока (модель выходит за свой блок на полблока с каждой стороны),
 * висит на потолке или на стене, на пол не ставится. Тёмная, пока работает генератор; без него горит красным.
 * Красный свет вокруг рисует шейдер FOOTAGE_bh (client/EmergencyLights передаёт ему лампы рядом),
 * обычный свет блока слабый, чтобы не перебивать красный белым.
 *
 * Щитки на неё не действуют, Жильца она не держит, разбить её нельзя (прочность как у бедрока).
 * Своего учёта в SabotageData у неё нет: лампа сама раз в полсекунды смотрит, выключен ли генератор
 * (Sabotage.generatorOff), через запланированный тик, который сохраняется в чанке вместе с миром.
 *
 * WALL=false (потолок): FACING задаёт длинную ось. WALL=true (стена): FACING = куда лампа смотрит.
 */
public class EmergencyLampBlock extends Block {
    public static final BooleanProperty LIT = BlockStateProperties.LIT;
    public static final BooleanProperty WALL = BooleanProperty.create("wall");
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    private static final int CHECK_TICKS = 10;
    private static final VoxelShape CEILING_X = Block.box(0, 10, 5, 16, 16, 11);
    private static final VoxelShape CEILING_Z = Block.box(5, 10, 0, 11, 16, 16);
    private static final VoxelShape WALL_S = Block.box(0, 5, 0, 16, 11, 6);
    private static final VoxelShape WALL_N = Block.box(0, 5, 10, 16, 11, 16);
    private static final VoxelShape WALL_E = Block.box(0, 5, 0, 6, 11, 16);
    private static final VoxelShape WALL_W = Block.box(10, 5, 0, 16, 11, 16);

    public EmergencyLampBlock(Properties props) {
        super(props);
        registerDefaultState(stateDefinition.any().setValue(LIT, false).setValue(WALL, false).setValue(FACING, Direction.EAST));
    }

    /** Лампа под потолком, длинная ось вдоль X (alongX) или вдоль Z. */
    public static BlockState ceiling(BlockState base, boolean alongX) {
        return base.setValue(WALL, false).setValue(FACING, alongX ? Direction.EAST : Direction.SOUTH);
    }

    /**
     * Лампа под потолком, длинная ось там, где с обеих сторон свободно (плафон выходит на полблока в соседние блоки).
     * free(d) = свободен ли соседний блок в сторону d. Если тесно везде, вдоль X.
     */
    public static BlockState ceilingFitting(BlockState base, java.util.function.Predicate<Direction> free) {
        boolean x = free.test(Direction.EAST) && free.test(Direction.WEST);
        boolean z = free.test(Direction.NORTH) && free.test(Direction.SOUTH);
        return ceiling(base, x || !z);
    }

    /** Лампа на стене; facing = куда она светит (стена с обратной стороны). */
    public static BlockState wall(BlockState base, Direction facing) {
        return base.setValue(WALL, true).setValue(FACING, facing);
    }

    /** Середина светящейся трубки в мире: отсюда шейдер считает красный свет. */
    public static Vec3 lightPos(BlockPos pos, BlockState state) {
        Vec3 c = Vec3.atCenterOf(pos);
        if (!state.getValue(WALL)) return c.add(0, 0.2, 0);
        Direction f = state.getValue(FACING);
        return c.add(f.getStepX() * -0.2, 0, f.getStepZ() * -0.2);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(LIT, WALL, FACING);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        Direction face = ctx.getClickedFace();
        if (face == Direction.UP) return null;  // на пол аварийная лампа не ставится
        if (face == Direction.DOWN) return ceiling(defaultBlockState(), ctx.getHorizontalDirection().getAxis() == Direction.Axis.X);
        return wall(defaultBlockState(), face);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        Direction f = state.getValue(FACING);
        if (!state.getValue(WALL)) return f.getAxis() == Direction.Axis.X ? CEILING_X : CEILING_Z;
        return switch (f) {
            case NORTH -> WALL_N;
            case EAST -> WALL_E;
            case WEST -> WALL_W;
            default -> WALL_S;
        };
    }

    @Override
    public void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean isMoving) {
        super.onPlace(state, level, pos, oldState, isMoving);
        if (!level.isClientSide && !state.is(oldState.getBlock())) level.scheduleTick(pos, this, 1);
    }

    @Override
    public void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        boolean lit = Sabotage.generatorOff(level) || com.talviom.bodycamhorror.lobby.LobbyTraining.forcedLit(pos);
        if (state.getValue(LIT) != lit) level.setBlock(pos, state.setValue(LIT, lit), 3);
        level.scheduleTick(pos, this, CHECK_TICKS);
    }
}
