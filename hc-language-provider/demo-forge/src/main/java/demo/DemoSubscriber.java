package demo;

import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.apache.logging.log4j.LogManager;

/** Proves the loader registers automatic event subscribers like every other loader: nothing here is wired up by hand. */
@Mod.EventBusSubscriber(modid = "hc_loader_demo")
public final class DemoSubscriber {
    @SubscribeEvent
    public static void onServerStarting(ServerStartingEvent event) {
        LogManager.getLogger().info("[hc loader demo] an automatic subscriber ran: the server is starting");
    }
}
