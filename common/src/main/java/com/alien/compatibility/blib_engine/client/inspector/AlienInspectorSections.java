package com.alien.compatibility.blib_engine.client.inspector;

import com.blib.engine.api.client.v1.inspector.InspectorSectionRegistry;

/**
 * Registers avp_alien's sections in the BLib engine workspace's Inspector panel, from
 * {@code AlienClient#runInitialization}. Each section's type id filter keeps it to its own faction kind.
 */
public final class AlienInspectorSections {

    private AlienInspectorSections() {}

    public static void register() {
        InspectorSectionRegistry.register(new LocationFactionInspectorSection());
        InspectorSectionRegistry.register(new LineageFactionInspectorSection());
        InspectorSectionRegistry.register(new VariantFactionInspectorSection());
        InspectorSectionRegistry.register(new HiveConfigInspectorSection());
    }
}
