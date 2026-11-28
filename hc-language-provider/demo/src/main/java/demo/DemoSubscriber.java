package demo;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import org.apache.logging.log4j.LogManager;

/** Proves the loader registers automatic event subscribers like every other loader: nothing here is wired up by hand. */
@EventBusSubscriber(modid = "hc_loader_demo")
public final class DemoSubscriber {
    @SubscribeEvent
    public static void onServerStarting(ServerStartingEvent event) {
        LogManager.getLogger().info("[hc loader demo] an automatic subscriber ran: the server is starting");
    }
}
