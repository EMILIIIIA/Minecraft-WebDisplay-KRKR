package net.montoyo.wd.compat;

import net.montoyo.wd.gal.RemoteInput;
import snownee.jade.api.IWailaClientRegistration;
import snownee.jade.api.IWailaPlugin;
import snownee.jade.api.WailaPlugin;

/** Discovered by Jade only. The optional API never appears in WebDisplays' HUD handler. */
@WailaPlugin("webdisplays")
public final class JadeKeyboardPlugin implements IWailaPlugin {
    @Override
    public void registerClient(IWailaClientRegistration registration) {
        Client.register(registration);
    }

    // Keep client-only callback signatures out of the class loaded by a dedicated server.
    private static final class Client {
        static void register(IWailaClientRegistration registration) {
            registration.addAfterRenderCallback((box, bounds, graphics, accessor) -> {
                // Jade's animated rect is already in scaled GUI coordinates.
                if (RemoteInput.active()) RemoteInput.jadeTooltip(bounds.rect);
            });
        }
    }
}
