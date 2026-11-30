package com.talviom.bodycamhorror.weather;

import com.talviom.bodycamhorror.BodycamHorror;
import com.talviom.bodycamhorror.HorrorConfig;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * 1.0: на улице всегда идёт дождь, изредка далеко гремит гром.
 *
 * Готовый мир построен на своём биоме bodycamhorror:dead_rain (data/bodycamhorror/worldgen/biome): как пустота, но с
 * осадками. В биоме the_void осадков нет, поэтому раньше /weather rain ничего не показывал. Постройка «Больницы»
 * перекрашивает биом под картой и лобби (paintBiome), так что дождь работает и в старом мире после перестройки.
 *
 * Погода держится обычным дождём без грозы: гроза в игре бьёт молниями со вспышками и поджогами. Вместо неё сервер
 * раз в thunderMinSeconds..thunderMaxSeconds проигрывает всем один и тот же далёкий раскат (ванильный звук грома,
 * низко и тихо), под крышей ещё тише. Глухой дождь внутри зданий даёт сама игра: под крышей она играет
 * weather.rain.above, а Sound Physics глушит его через стены и перекрытия.
 */
public final class RainWeather {
    public static final ResourceLocation BIOME = new ResourceLocation(BodycamHorror.MOD_ID, "dead_rain");

    private static int thunderIn = -1;

    private RainWeather() {}

    /**
     * Ставит биом с дождём в прямоугольнике мира (углы в любом порядке). Командой fillbiome кусками,
     * потому что у неё предел 32768 блоков за раз; чанки перед каждым куском загружаются.
     */
    public static void paintBiome(ServerLevel level, BlockPos a, BlockPos b) {
        if (!level.registryAccess().registryOrThrow(Registries.BIOME).containsKey(BIOME)) {
            BodycamHorror.LOGGER.warn("Biome {} is missing, rain will not show on the map", BIOME);
            return;
        }
        int x1 = Math.min(a.getX(), b.getX()), x2 = Math.max(a.getX(), b.getX());
        int y1 = Math.min(a.getY(), b.getY()), y2 = Math.max(a.getY(), b.getY());
        int z1 = Math.min(a.getZ(), b.getZ()), z2 = Math.max(a.getZ(), b.getZ());
        CommandSourceStack src = level.getServer().createCommandSourceStack()
                .withLevel(level).withPermission(4).withSuppressedOutput();
        int failed = 0;
        for (int y = y1; y <= y2; y += 48) {
            int yb = Math.min(y + 47, y2);
            for (int x = x1; x <= x2; x += 16) {
                int xb = Math.min(x + 15, x2);
                for (int z = z1; z <= z2; z += 32) {
                    int zb = Math.min(z + 31, z2);
                    for (int cx = x >> 4; cx <= xb >> 4; cx++)
                        for (int cz = z >> 4; cz <= zb >> 4; cz++) level.getChunk(cx, cz);
                    String cmd = "fillbiome " + x + " " + y + " " + z + " " + xb + " " + yb + " " + zb + " " + BIOME;
                    if (level.getServer().getCommands().performPrefixedCommand(src, cmd) <= 0) failed++;
                }
            }
        }
        if (failed > 0) BodycamHorror.LOGGER.warn("fillbiome {}: {} pieces failed", BIOME, failed);
    }

    private static int nextThunder(RandomSource r) {
        int min = HorrorConfig.THUNDER_MIN_SECONDS.get();
        int max = Math.max(min, HorrorConfig.THUNDER_MAX_SECONDS.get());
        return (min + r.nextInt(max - min + 1)) * 20;
    }

    private static void tick(ServerLevel level) {
        if (!HorrorConfig.ALWAYS_RAIN.get()) return;
        if (level.getGameTime() % 100 == 0 && (!level.isRaining() || level.isThundering())) {
            level.setWeatherParameters(0, 1_000_000, true, false);
        }
        if (HorrorConfig.THUNDER_MIN_SECONDS.get() <= 0) return;
        if (thunderIn < 0) thunderIn = nextThunder(level.random);
        if (--thunderIn > 0) return;
        thunderIn = nextThunder(level.random);
        if (level.getRainLevel(1f) < 0.5f) return;
        float pitch = 0.5f + level.random.nextFloat() * 0.2f;
        float loud = 0.35f + level.random.nextFloat() * 0.2f;
        for (ServerPlayer p : level.players()) {
            BlockPos at = BlockPos.containing(p.getEyePosition());
            if (level.getBiome(at).value().getPrecipitationAt(at) != Biome.Precipitation.RAIN) continue;
            float vol = level.canSeeSky(at) ? loud : loud * 0.45f;
            p.playNotifySound(SoundEvents.LIGHTNING_BOLT_THUNDER, SoundSource.WEATHER, vol, pitch);
        }
    }

    @Mod.EventBusSubscriber(modid = BodycamHorror.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
    public static final class RainWeatherEvents {
        @SubscribeEvent
        public static void onRainWeatherTick(TickEvent.LevelTickEvent e) {
            if (e.phase != TickEvent.Phase.END || e.level.isClientSide()) return;
            if (e.level.dimension() != Level.OVERWORLD) return;
            tick((ServerLevel) e.level);
        }
    }
}
