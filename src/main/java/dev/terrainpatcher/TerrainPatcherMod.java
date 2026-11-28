package dev.terrainpatcher;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.AddPackFindersEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Loads a virtual data pack that patches WWOO's biome JSONs in memory.
 *
 * <p>No game classes are transformed and no files are written.  The pack is
 * built from the WWOO jar that is already installed next to this mod.</p>
 */
@Mod(TerrainPatcherMod.MOD_ID)
public final class TerrainPatcherMod {
    public static final String MOD_ID = "terrainpatcher";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    public TerrainPatcherMod(IEventBus modBus, ModContainer container) {
        modBus.addListener(this::onAddPackFinders);
        NeoForge.EVENT_BUS.addListener(this::onServerStarted);
    }

    private void onAddPackFinders(AddPackFindersEvent event) {
        PatchedBiomePack.register(event);
    }

    private void onServerStarted(ServerStartedEvent event) {
        PatchedBiomePack.logSummary(event.getServer());
    }
}
