package com.alien.fabric.data.hive_unit_purchase;

import com.alien.common.data.HiveUnitPurchaseReloadListener;
import com.alien.common.gameplay.hive.economy.HiveUnitPurchase;
import com.alien.common.gameplay.hive.economy.HiveUnitPurchaseCondition;
import com.alien.common.registry.init.AlienEntityTypes;
import com.mojang.serialization.JsonOps;
import net.fabricmc.fabric.api.datagen.v1.FabricDataOutput;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.data.CachedOutput;
import net.minecraft.data.DataProvider;
import net.minecraft.data.PackOutput;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

public class HiveUnitPurchaseDataProvider implements DataProvider {

    private static final double POPULATION_BIOMASS_COST_SCALE = HiveUnitPurchase.DEFAULT_POPULATION_BIOMASS_COST_SCALE;

    private final FabricDataOutput output;

    private final Map<ResourceLocation, HiveUnitPurchase> purchasesById = new LinkedHashMap<>();

    public HiveUnitPurchaseDataProvider(FabricDataOutput output) {
        this.output = output;
    }

    // ---- Worker costs. Cheap on purpose: every soldier is a promoted worker, so worker cost is paid on every unit.
    private static final int DRONE_BIOMASS = 10;

    private static final int RUNNER_BIOMASS = 10;

    private static final int SPITTER_BIOMASS = 15;

    /**
     * Predalien: still one egg, but three times a spitter's biomass and three times the population cost scale, so its
     * price climbs with hive size three times as steeply.
     */
    private static final int PREDALIEN_BIOMASS = 45;

    private static final int PREDALIEN_COST_MULTIPLIER = 3;

    // ---- Pool caps. All of these sit OUTSIDE the hive member cap.
    private static final int SPITTER_CAP = 60;

    /**
     * Hive-grown predaliens are opt-in (see AlienGameRules) and only produced while avp_predator is loaded
     * (HiveBalanceTask), so the cap keeps them a handful of elites.
     */
    private static final int PREDALIEN_CAP = 10;

    private static final int WARRIOR_CAP = 50;

    private static final int PROWLER_CAP = 70;

    private static final int PRAETORIAN_CAP = 20;

    private static final int CRUSHER_CAP = 20;

    private static final int BURSTER_CAP = 40;

    private static final int CHRYSALIS_CAP = 20;

    private static final int RAZOR_CLAW_CAP = 20;

    private static final int RAVAGER_CAP = 10;

    private static final int CARRIER_CAP = 10;

    private static final int HARBINGER_BIOMASS = 200;

    /** A hive must reach this size before it starts promoting workers into soldiers. */
    private static final int MILITARY_MIN_POPULATION = 50;

    private static final int HARBINGER_MIN_POPULATION = 100;

    private void generate() {
        addVariantPurchases(
            new VariantEntities(
                AlienEntityTypes.DRONE.get(),
                AlienEntityTypes.RUNNER.get(),
                AlienEntityTypes.WARRIOR.get(),
                AlienEntityTypes.PRAETORIAN.get(),
                AlienEntityTypes.PROWLER.get(),
                AlienEntityTypes.CRUSHER.get(),
                AlienEntityTypes.RAVAGER.get(),
                AlienEntityTypes.RAZOR_CLAW.get(),
                AlienEntityTypes.BURSTER.get(),
                AlienEntityTypes.CARRIER.get(),
                AlienEntityTypes.CHRYSALIS.get(),
                AlienEntityTypes.HARBINGER.get(),
                AlienEntityTypes.OVOMORPH.get(),
                AlienEntityTypes.SPITTER.get(),
                AlienEntityTypes.PREDALIEN.get()
            )
        );
        addVariantPurchases(
            new VariantEntities(
                AlienEntityTypes.ABERRANT_DRONE.get(),
                AlienEntityTypes.ABERRANT_RUNNER.get(),
                AlienEntityTypes.ABERRANT_WARRIOR.get(),
                AlienEntityTypes.ABERRANT_PRAETORIAN.get(),
                AlienEntityTypes.ABERRANT_PROWLER.get(),
                AlienEntityTypes.ABERRANT_CRUSHER.get(),
                AlienEntityTypes.ABERRANT_RAVAGER.get(),
                AlienEntityTypes.ABERRANT_RAZOR_CLAW.get(),
                AlienEntityTypes.ABERRANT_BURSTER.get(),
                AlienEntityTypes.ABERRANT_CARRIER.get(),
                AlienEntityTypes.ABERRANT_CHRYSALIS.get(),
                AlienEntityTypes.ABERRANT_HARBINGER.get(),
                AlienEntityTypes.ABERRANT_OVOMORPH.get(),
                AlienEntityTypes.ABERRANT_SPITTER.get(),
                AlienEntityTypes.ABERRANT_PREDALIEN.get()
            )
        );
        addVariantPurchases(
            new VariantEntities(
                AlienEntityTypes.NETHER_DRONE.get(),
                AlienEntityTypes.NETHER_RUNNER.get(),
                AlienEntityTypes.NETHER_WARRIOR.get(),
                AlienEntityTypes.NETHER_PRAETORIAN.get(),
                AlienEntityTypes.NETHER_PROWLER.get(),
                AlienEntityTypes.NETHER_CRUSHER.get(),
                AlienEntityTypes.NETHER_RAVAGER.get(),
                AlienEntityTypes.NETHER_RAZOR_CLAW.get(),
                AlienEntityTypes.NETHER_BURSTER.get(),
                AlienEntityTypes.NETHER_CARRIER.get(),
                AlienEntityTypes.NETHER_CHRYSALIS.get(),
                AlienEntityTypes.NETHER_HARBINGER.get(),
                AlienEntityTypes.NETHER_OVOMORPH.get(),
                AlienEntityTypes.NETHER_SPITTER.get(),
                AlienEntityTypes.NETHER_PREDALIEN.get()
            )
        );
    }

    private void addVariantPurchases(VariantEntities entities) {
        // Pools: workers count against the member cap; every other caste has its own cap outside it (spitters 60,
        // warriors
        // 50, prowlers 70, praetorians 20, crushers 20, bursters 40, chrysalises 20, razor claws 20, ravagers 10,
        // carriers
        // 10, harbingers one per raid chamber), so an army never squeezes out its drones. Every strain runs the same
        // rules.

        // Basic egg-born castes: cheap and fast, since every promotion consumes one.
        add(
            new HiveUnitPurchase(
                entities.drone(),
                DRONE_BIOMASS,
                POPULATION_BIOMASS_COST_SCALE,
                0,
                0,
                List.of(input(entities.ovomorph())),
                List.of()
            )
        );
        add(
            new HiveUnitPurchase(
                entities.runner(),
                RUNNER_BIOMASS,
                POPULATION_BIOMASS_COST_SCALE,
                0,
                0,
                List.of(input(entities.ovomorph())),
                List.of()
            )
        );
        add(
            new HiveUnitPurchase(
                entities.spitter(),
                SPITTER_BIOMASS,
                POPULATION_BIOMASS_COST_SCALE,
                0,
                0,
                List.of(input(entities.ovomorph())),
                List.of(max(entities.spitter(), SPITTER_CAP))
            )
        );

        // Predaliens are another egg-born caste here, so a hive needs no predator host. HiveBalanceTask only asks for
        // one
        // while avp_predator is loaded.
        add(
            new HiveUnitPurchase(
                entities.predalien(),
                PREDALIEN_BIOMASS,
                POPULATION_BIOMASS_COST_SCALE * PREDALIEN_COST_MULTIPLIER,
                0,
                0,
                List.of(input(entities.ovomorph())),
                List.of(max(entities.predalien(), PREDALIEN_CAP))
            )
        );

        // ---- The standing army: royal jelly promotions, once the hive reaches MILITARY_MIN_POPULATION.
        add(
            new HiveUnitPurchase(
                entities.warrior(),
                0,
                POPULATION_BIOMASS_COST_SCALE,
                1,
                0,
                List.of(input(entities.drone())),
                List.of(new HiveUnitPurchaseCondition.MinPopulation(MILITARY_MIN_POPULATION), max(entities.warrior(), WARRIOR_CAP))
            )
        );
        add(
            new HiveUnitPurchase(
                entities.prowler(),
                0,
                POPULATION_BIOMASS_COST_SCALE,
                1,
                0,
                List.of(input(entities.runner())),
                List.of(new HiveUnitPurchaseCondition.MinPopulation(MILITARY_MIN_POPULATION), max(entities.prowler(), PROWLER_CAP))
            )
        );

        // ---- Elites: the queen's guard and defenders; they do not raid. Gated on the army being half-built, and a
        // praetorian eats a warrior, so elites self-throttle and stay rare.
        add(
            new HiveUnitPurchase(
                entities.praetorian(),
                0,
                POPULATION_BIOMASS_COST_SCALE,
                1,
                0,
                List.of(input(entities.warrior())),
                List.of(min(entities.warrior(), WARRIOR_CAP / 2), max(entities.praetorian(), PRAETORIAN_CAP))
            )
        );
        // Crusher: gated on a living harbinger like the heavy line, not on a deep prowler pool (which no hive reached).
        // HiveBalanceTask alternates 2 chrysalises to 1 crusher so they don't starve each other. Paid in royal jelly.
        add(
            new HiveUnitPurchase(
                entities.crusher(),
                0,
                POPULATION_BIOMASS_COST_SCALE,
                1,
                0,
                List.of(input(entities.prowler())),
                List.of(min(entities.harbinger(), 1), max(entities.crusher(), CRUSHER_CAP))
            )
        );

        // ---- The scourge tier: raid-only castes, paid for in SCOURGE jelly and gated on a living harbinger.
        // Kill the harbinger and this entire production line stops.
        add(scourge(entities.burster(), entities.runner(), 1, BURSTER_CAP, entities.harbinger()));
        add(scourge(entities.chrysalis(), entities.prowler(), 1, CHRYSALIS_CAP, entities.harbinger()));
        add(scourge(entities.razorClaw(), entities.runner(), 2, RAZOR_CLAW_CAP, entities.harbinger()));
        add(scourge(entities.ravager(), entities.warrior(), 1, RAVAGER_CAP, entities.harbinger()));
        add(scourge(entities.carrier(), entities.drone(), 1, CARRIER_CAP, entities.harbinger()));

        // ---- The harbinger: the raid key. A promoted praetorian, and the hive's scourge-jelly factory.
        add(
            new HiveUnitPurchase(
                entities.harbinger(),
                HARBINGER_BIOMASS,
                POPULATION_BIOMASS_COST_SCALE,
                0,
                1,
                List.of(input(entities.praetorian())),
                List.of(
                    new HiveUnitPurchaseCondition.MinPopulation(HARBINGER_MIN_POPULATION),
                    // One per raid chamber: an ordinary hive fields one harbinger; only an empress-backed hive builds a
                    // second chamber.
                    new HiveUnitPurchaseCondition.MaxPerRaidChamber(entities.harbinger())
                )
            )
        );
    }

    /** A scourge caste: consumes an army/worker body, paid in scourge jelly, and needs a living harbinger. */
    private HiveUnitPurchase scourge(
        EntityType<?> output,
        EntityType<?> consumed,
        int scourgeJelly,
        int cap,
        EntityType<?> harbinger
    ) {
        return new HiveUnitPurchase(
            output,
            0,
            POPULATION_BIOMASS_COST_SCALE,
            0,
            scourgeJelly,
            List.of(input(consumed)),
            List.of(min(harbinger, 1), max(output, cap))
        );
    }

    private static HiveUnitPurchaseCondition min(EntityType<?> entity, int value) {
        return new HiveUnitPurchaseCondition.MinEntityCountInLocation(entity, value);
    }

    private static HiveUnitPurchaseCondition max(EntityType<?> entity, int value) {
        return new HiveUnitPurchaseCondition.MaxEntityCountInLocation(entity, value);
    }

    private static HiveUnitPurchase.InputEntity input(EntityType<?> entityType) {
        return new HiveUnitPurchase.InputEntity(entityType, 1);
    }

    private static HiveUnitPurchaseCondition.MinEntityCountInLocation harbingerRequired(VariantEntities entities) {
        return new HiveUnitPurchaseCondition.MinEntityCountInLocation(entities.harbinger(), 1);
    }

    private void add(HiveUnitPurchase purchase) {
        purchasesById.put(BuiltInRegistries.ENTITY_TYPE.getKey(purchase.outputEntity()), purchase);
    }

    @Override
    public final @NotNull CompletableFuture<?> run(CachedOutput cached) {
        generate();

        var pathProvider = output.createPathProvider(
            PackOutput.Target.DATA_PACK,
            HiveUnitPurchaseReloadListener.DIRECTORY_NAME
        );
        var futures = new ArrayList<CompletableFuture<?>>();

        for (var entry : purchasesById.entrySet()) {
            var filePath = pathProvider.json(entry.getKey());
            var jsonElement = HiveUnitPurchase.CODEC.encodeStart(JsonOps.INSTANCE, entry.getValue()).getOrThrow();
            futures.add(DataProvider.saveStable(cached, jsonElement, filePath));
        }

        return CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new));
    }

    @Override
    public final @NotNull String getName() {
        return "Hive Unit Purchases";
    }

    private record VariantEntities(
        EntityType<?> drone,
        EntityType<?> runner,
        EntityType<?> warrior,
        EntityType<?> praetorian,
        EntityType<?> prowler,
        EntityType<?> crusher,
        EntityType<?> ravager,
        EntityType<?> razorClaw,
        EntityType<?> burster,
        EntityType<?> carrier,
        EntityType<?> chrysalis,
        EntityType<?> harbinger,
        EntityType<?> ovomorph,
        EntityType<?> spitter,
        EntityType<?> predalien
    ) {}
}
