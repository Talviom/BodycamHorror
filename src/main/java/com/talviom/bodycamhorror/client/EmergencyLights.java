package com.talviom.bodycamhorror.client;

import com.talviom.bodycamhorror.BodycamHorror;
import com.talviom.bodycamhorror.sabotage.EmergencyLampBlock;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * 1.1: красный свет аварийных ламп для шейдера FOOTAGE_bh. Раньше красным становился весь экран, когда игрок
 * подходил к лампе ближе 9 блоков (ShaderState.emergency), а сама лампа светила белым. Теперь шейдер рисует
 * у каждой горящей лампы настоящий точечный красный свет (~8 блоков) и тусклый ореол в воздухе,
 * одинаково видный и вблизи, и издалека.
 *
 * Шейдер получает до SLOTS ближайших к камере горящих ламп: bhLamp{i} (xyz относительно камеры, w = яркость),
 * bhLampMin{i}/bhLampMax{i} — коробка, куда этот свет вообще может попасть. Коробку считаем здесь лучами
 * от лампы по осям до ближайшей стены (не дальше REACH), поэтому сквозь стену в соседнюю комнату красный не просачивается.
 *
 * Лампы ищем раз в 2 секунды по палитрам секций чанков вокруг игрока (быстро пропускает секции без ламп),
 * а горит ли каждая — смотрим каждый тик. Без Oculus класс просто считает числа впустую.
 */
public final class EmergencyLights {
    public static final int SLOTS = 8;
    private static final int CHUNK_RADIUS = 3;
    private static final int REACH = 9;
    private static final int SCAN_TICKS = 40;
    private static final int BOX_TICKS = 100;
    private static final Random RND = new Random();

    private static final class Lamp {
        final BlockPos pos;
        Vec3 light;
        boolean lit;
        float level;
        float flick = 1f;
        int dipTicks;
        int onTicks;
        double minX, minY, minZ, maxX, maxY, maxZ;
        long boxAt = Long.MIN_VALUE;

        Lamp(BlockPos pos) {
            this.pos = pos;
        }
    }

    private static final Map<BlockPos, Lamp> LAMPS = new HashMap<>();
    private static final Lamp[] ACTIVE = new Lamp[SLOTS];
    private static Level lastLevel;
    private static int scanTicks;

    private EmergencyLights() {}

    // ---------- значения для шейдера (вызываются Oculus каждый кадр) ----------

    private static Vec3 cam() {
        return Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
    }

    public static Vector4f lamp(int i) {
        Lamp l = ACTIVE[i];
        if (l == null) return new Vector4f(0f, -10000f, 0f, 0f);
        Vec3 c = cam();
        return new Vector4f((float) (l.light.x - c.x), (float) (l.light.y - c.y), (float) (l.light.z - c.z), l.level * l.flick);
    }

    public static Vector3f boxMin(int i) {
        Lamp l = ACTIVE[i];
        if (l == null) return new Vector3f();
        Vec3 c = cam();
        return new Vector3f((float) (l.minX - c.x), (float) (l.minY - c.y), (float) (l.minZ - c.z));
    }

    public static Vector3f boxMax(int i) {
        Lamp l = ACTIVE[i];
        if (l == null) return new Vector3f();
        Vec3 c = cam();
        return new Vector3f((float) (l.maxX - c.x), (float) (l.maxY - c.y), (float) (l.maxZ - c.z));
    }

    // ---------- тик ----------

    private static void tick() {
        Minecraft mc = Minecraft.getInstance();
        Level level = mc.level;
        if (level == null || mc.player == null) {
            LAMPS.clear();
            java.util.Arrays.fill(ACTIVE, null);
            lastLevel = null;
            return;
        }
        if (level != lastLevel) {
            LAMPS.clear();
            lastLevel = level;
            scanTicks = 0;
        }
        if (--scanTicks <= 0) {
            scanTicks = SCAN_TICKS;
            scan(level, mc.player.blockPosition());
        }

        long now = level.getGameTime();
        int boxBudget = 2;
        for (Iterator<Lamp> it = LAMPS.values().iterator(); it.hasNext(); ) {
            Lamp l = it.next();
            BlockState s = level.getBlockState(l.pos);
            if (!(s.getBlock() instanceof EmergencyLampBlock)) {
                it.remove();
                continue;
            }
            l.light = EmergencyLampBlock.lightPos(l.pos, s);
            boolean wasLit = l.lit;
            l.lit = s.getValue(EmergencyLampBlock.LIT);
            if (l.lit && !wasLit) {
                l.level = 0f;
                l.onTicks = 0;
            }
            // boxAt == MIN_VALUE: коробки ещё нет (now - MIN_VALUE переполняется и даёт минус).
            if (l.lit && boxBudget > 0 && (l.boxAt == Long.MIN_VALUE || now - l.boxAt > BOX_TICKS)) {
                box(level, l);
                l.boxAt = now;
                boxBudget--;
            }
            // Старая лампа разгорается за секунду с запинками, гаснет сразу.
            // Запинки только первую секунду: иначе яркость застревала около 0.38 и лампа не разгоралась.
            if (l.lit) {
                l.onTicks++;
                l.level += (1f - l.level) * 0.09f;
                if (l.onTicks < 20 && RND.nextFloat() < 0.25f) l.level *= 0.55f;
            } else {
                l.level = 0f;
            }
            // Ровный свет с еле заметной дрожью и редким провалом на пару тиков.
            if (l.dipTicks > 0) {
                l.dipTicks--;
                l.flick = 0.35f + RND.nextFloat() * 0.2f;
            } else {
                l.flick += (0.93f + RND.nextFloat() * 0.07f - l.flick) * 0.5f;
                if (RND.nextFloat() < 0.003f) l.dipTicks = 2 + RND.nextInt(4);
            }
        }
        pickActive(mc.player.getEyePosition());
    }

    /** Все аварийные лампы в чанках вокруг игрока. */
    private static void scan(Level level, BlockPos center) {
        Set<BlockPos> found = new HashSet<>();
        int cx = center.getX() >> 4, cz = center.getZ() >> 4;
        for (int dx = -CHUNK_RADIUS; dx <= CHUNK_RADIUS; dx++) {
            for (int dz = -CHUNK_RADIUS; dz <= CHUNK_RADIUS; dz++) {
                LevelChunk chunk = level.getChunkSource().getChunk(cx + dx, cz + dz, false);
                if (chunk == null) continue;
                chunk.findBlocks(st -> st.getBlock() instanceof EmergencyLampBlock, (p, st) -> found.add(p.immutable()));
            }
        }
        LAMPS.keySet().retainAll(found);
        for (BlockPos p : found) LAMPS.computeIfAbsent(p, Lamp::new);
    }

    /**
     * Коробка, куда доходит свет лампы: от клетки лампы идём по каждой оси, пока не упрёмся в стену (не дальше REACH).
     * Раньше это была заливка воздуха, но она уходила через двери и лестницы, и коробка накрывала соседние палаты.
     * По горизонтали смотрим два ряда (ряд лампы и ряд под ним, оба выше дверей) и берём ближнюю стену.
     */
    private static void box(Level level, Lamp l) {
        BlockPos o = l.pos;
        int down = ray(level, o, Direction.DOWN, REACH);
        int up = ray(level, o, Direction.UP, REACH);
        BlockPos below = o.below();
        boolean belowOpen = down > 0;
        int[] h = new int[4];
        Direction[] dirs = {Direction.WEST, Direction.EAST, Direction.NORTH, Direction.SOUTH};
        for (int i = 0; i < 4; i++) {
            h[i] = ray(level, o, dirs[i], REACH);
            if (belowOpen) h[i] = Math.min(h[i], ray(level, below, dirs[i], REACH));
        }
        l.minX = o.getX() - h[0];
        l.maxX = o.getX() + h[1] + 1;
        l.minZ = o.getZ() - h[2];
        l.maxZ = o.getZ() + h[3] + 1;
        l.minY = o.getY() - down;
        l.maxY = o.getY() + up + 1;
    }

    /** Сколько проходимых клеток подряд от start в сторону d (без самой start). */
    private static int ray(Level level, BlockPos start, Direction d, int max) {
        BlockPos.MutableBlockPos p = start.mutable();
        for (int i = 1; i <= max; i++) {
            p.move(d);
            BlockState s = level.getBlockState(p);
            if (!s.isAir() && s.canOcclude()) return i - 1;
        }
        return max;
    }

    /** Ближайшие к глазам горящие лампы с готовой коробкой. */
    private static void pickActive(Vec3 eye) {
        List<Lamp> lit = new ArrayList<>();
        for (Lamp l : LAMPS.values()) {
            if (l.lit && l.level > 0.01f && l.boxAt != Long.MIN_VALUE) lit.add(l);
        }
        lit.sort((a, b) -> Double.compare(a.light.distanceToSqr(eye), b.light.distanceToSqr(eye)));
        for (int i = 0; i < SLOTS; i++) ACTIVE[i] = i < lit.size() ? lit.get(i) : null;
    }

    @Mod.EventBusSubscriber(modid = BodycamHorror.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
    public static final class EmergencyLightsEvents {
        @SubscribeEvent
        public static void onEmergencyLightsClientTick(TickEvent.ClientTickEvent e) {
            if (e.phase == TickEvent.Phase.END) tick();
        }
    }
}
