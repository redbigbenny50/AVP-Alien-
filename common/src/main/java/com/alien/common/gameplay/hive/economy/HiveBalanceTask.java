package com.alien.common.gameplay.hive.economy;

import com.alien.Alien;
import com.alien.common.gameplay.hive.convoy.Convoy;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.id.HiveLocationId;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.registry.HiveUnitPurchaseRegistry;
import com.alien.common.registry.init.AlienGameRules;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.alien.compatibility.avp_predator.AVPPredator;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Hive buy task, run from {@link HiveLocationRegistry#tick}. For each living location it counts tracked castes (loaded
 * + reserves), buys a new basic unit while under the cap and resources allow, and spends on composition upgrades toward
 * the policy ratios alongside that growth.
 */
public final class HiveBalanceTask {

    /** How many chrysalises a hive may buy before a crusher jumps the queue. */
    private static final int CHRYSALISES_PER_CRUSHER = 2;

    /**
     * Chrysalises bought since this location last bought a crusher. Transient: a restart at worst lets one extra pair
     * through.
     */
    private static final Map<HiveLocationId, Integer> CHRYSALISES_SINCE_CRUSHER = new HashMap<>();

    private static final TagKey<EntityType<?>>[] POPULATION_FILL_CASTES = new TagKey[] {
        AlienEntityTypeTags.RUNNERS,
        AlienEntityTypeTags.DRONES
    };

    private HiveBalanceTask() {}

    /**
     * Castes with their own caps, which do not count against the worker member cap: the standing army, the queen's
     * guard, spitters and the scourge tier.
     */
    @SuppressWarnings("unchecked")
    private static final TagKey<EntityType<?>>[] MILITARY_CASTES = new TagKey[] {
        AlienEntityTypeTags.WARRIORS,
        AlienEntityTypeTags.PROWLERS,
        AlienEntityTypeTags.PRAETORIANS,
        AlienEntityTypeTags.CRUSHERS,
        AlienEntityTypeTags.SPITTERS,
        AlienEntityTypeTags.PREDALIENS,
        AlienEntityTypeTags.BURSTERS,
        AlienEntityTypeTags.CHRYSALISES,
        AlienEntityTypeTags.RAZOR_CLAWS,
        AlienEntityTypeTags.RAVAGERS,
        AlienEntityTypeTags.CARRIERS,
        AlienEntityTypeTags.HARBINGERS
    };

    /** The room whose count caps the harbinger. A second one requires empress influence to build. */
    private static final String RAID_CHAMBER_ROOM_TYPE = "chamber_raid";

    /**
     * Base non-queen worker ceiling, raised under empress influence (see {@link #memberCapFor}). Public so the
     * empress's last stand can measure how far short her seat is.
     */
    public static final int MEMBER_CAP = 250;

    /**
     * Each lineage is evaluated once per this many ticks, picked by its id hash, so the work spreads across ticks.
     * About once a second is enough.
     */
    private static final int LINEAGE_BUCKET_TICKS = 20;

    /** Offset within the bucket window, distinct per scan, so one lineage's economy tasks land on different ticks. */
    private static final int BUCKET_PHASE = 7;

    /**
     * Reused snapshot buffer for the faction scan (server thread only), so iterating a snapshot allocates nothing per
     * tick.
     */
    private static final java.util.List<net.minecraft.resources.ResourceLocation> SCAN_SCRATCH =
        new java.util.ArrayList<>();

    public static void scanAll(MinecraftServer server) {
        var config = HiveLocationRegistry.INSTANCE.config();
        var populationPerChunk = config.populationPerChunk();
        var currentTick = server.overworld().getGameTime();

        SCAN_SCRATCH.clear();
        SCAN_SCRATCH.addAll(Alien.MOD.factions().getAllIds());
        for (var factionId : SCAN_SCRATCH) {
            if (!LineageIds.isLineageId(factionId)) {
                continue;
            }
            // A purchase lands within a second instead of this tick; this is the heaviest scan in the hive system.
            if (Math.floorMod(currentTick - factionId.hashCode(), LINEAGE_BUCKET_TICKS) != BUCKET_PHASE) {
                continue;
            }
            var faction = Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage) || !lineage.isAlive()) {
                continue;
            }
            for (var location : new ArrayList<>(lineage.locationsById().values())) {
                if (com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.isEndStyle(server, location)) {
                    continue; // End-style: no growth or purchasing; the bank holds what the player supplied
                }
                if (!location.isAlive() || location.isInhibited()) {
                    continue; // inhibited locations run no economy: no biomass spend, no jelly, no purchases.
                }
                evaluate(server, location, lineage, populationPerChunk);
            }
        }
    }

    /**
     * Unloaded hives breed workers only (drones and runners), up to this many members, which keeps them below the size
     * that triggers spreading.
     */
    public static final int UNLOADED_WORKER_CAP = 50;

    /** One unloaded worker birth per this many ticks per hive (7.5 seconds). */
    private static final long UNLOADED_BIRTH_INTERVAL_TICKS = 150L;

    /** Each hive's last unloaded birth tick. Transient; a restart starts the clock again. */
    private static final Map<HiveLocationId, Long> LAST_UNLOADED_BIRTH = new HashMap<>();

    /** Drops the birth clocks when the server stops, so they don't carry into the next world. */
    public static void clear() {
        LAST_UNLOADED_BIRTH.clear();
        CHRYSALISES_SINCE_CRUSHER.clear();
    }

    private static void evaluate(MinecraftServer server, HiveLocation location, LineageFactionData lineage, int populationPerChunk) {
        var level = server.getLevel(location.dimension());

        if (
            level != null
                && !com.alien.common.gameplay.hive.tick.HiveLocationLoadedTickTask.hasLoadedClaimedChunk(level, location)
        ) {
            evaluateUnloaded(server, location, lineage, level.getGameTime());
            return;
        }

        // Loaded again: the unloaded birth clock is not needed (and the entry would otherwise outlive a dead hive).
        LAST_UNLOADED_BIRTH.remove(location.id());

        // Founding lockout: a queen-founded hive buys no units until its queen is reproductive, so biomass goes to her
        // ovipositor first. Queenless hives are unaffected.
        if (location.founderId() != null && !location.reproductiveEstablished()) {
            return;
        }
        var pop = CastePopulation.popByCaste(location);
        var totalPop = pop.values().stream().mapToInt(Integer::intValue).sum();

        // Ceiling on working adults (reserve-bred, for parties and defense): MEMBER_CAP, scaled under empress
        // influence. The queen, eggs and the founding retinue (1 praetorian + 2 drones) are exempt; other sources still
        // count.
        var memberCap = memberCapFor(location);
        var workingAdults = workingAdults(location, pop);
        if (workingAdults >= memberCap) {
            return;
        }
        var chunks = location.claimedChunks().size();
        var cap = populationPerChunk * chunks;
        if (cap <= 0 || totalPop > cap) {
            return;
        }
        if (CastePopulation.countCaste(location, AlienEntityTypeTags.QUEENS) <= 0) {
            // A seated founder who is just out of the loaded area still lays: wait for her. A truly queenless hive
            // (founder dead) only keeps up its workforce from the eggs it already has, banked first and then the
            // nursery's (EggStock), so raiding the nurseries starves it. Everything this fill buys (drones, runners and
            // the odd spitter or predalien) is paid in eggs; it promotes no soldiers.
            if (location.founderId() == null && totalPop < cap) {
                tryFillPopulation(server, location, lineage, pop, chunks, totalPop);
            }
            return;
        }

        // Grow the workforce...
        if (totalPop < cap) {
            tryFillPopulation(server, location, lineage, pop, chunks, totalPop);
        }

        // ...and militarise alongside it, not only once full: parties drain reserves, so a full cap was never reached.
        // Promotions cost royal jelly, not biomass, and each purchase's own conditions decide when it is allowed.
        tryBalanceComposition(server, location, lineage, pop, chunks, totalPop);
    }

    /**
     * The unloaded economy: drones and runners only, while the hive holds fewer than {@link #UNLOADED_WORKER_CAP}
     * members, at most one birth per {@link #UNLOADED_BIRTH_INTERVAL_TICKS}. Also runs for a founding hive and for a
     * daughter whose founder queen is still en route. The cap counts every member, banked and loaded.
     */
    private static void evaluateUnloaded(MinecraftServer server, HiveLocation location, LineageFactionData lineage, long now) {
        var last = LAST_UNLOADED_BIRTH.get(location.id());

        if (last != null && now - last < UNLOADED_BIRTH_INTERVAL_TICKS && now >= last) {
            return;
        }

        var pop = CastePopulation.popByCaste(location);
        // Members standing in unloaded chunks count here: after a restart they are not loaded and not banked, and the
        // hive bought workers to replace a population it still had.
        var totalPop = pop.values().stream().mapToInt(Integer::intValue).sum() + CastePopulation.awayXenomorphCount(location);

        if (totalPop >= UNLOADED_WORKER_CAP) {
            return;
        }

        // A queen in an unloaded chunk is not in the loaded count and is never banked, so the seated founder counts
        // too (founderId is cleared when she dies). Without it no unloaded hive with a queen ever bred.
        if (
            CastePopulation.countCaste(location, AlienEntityTypeTags.QUEENS) <= 0
                && location.founderId() == null
                && !founderQueenEnRoute(lineage, location)
        ) {
            return;
        }

        // Drones and runners in the usual order, never through caste substitution.
        for (var caste : populationFillOrder(pop, Math.max(1, location.claimedChunks().size()))) {
            if (caste != AlienEntityTypeTags.DRONES && caste != AlienEntityTypeTags.RUNNERS) {
                continue;
            }

            if (abstractWorkerBirth(location, lineage, caste)) {
                // Drop clocks of hives that died while unloaded, so the map holds only live hives.
                LAST_UNLOADED_BIRTH.keySet().removeIf(id -> HiveLocationRegistry.INSTANCE.get(id) == null);
                LAST_UNLOADED_BIRTH.put(location.id(), now);
                // Only dirty factions are saved, so mark the birth here rather than rely on another tick to do it.
                lineage.markDirty();
                return;
            }
        }
    }

    /**
     * One abstract worker birth: pays the caste's normal biomass cost and banks one worker in reserves. No egg is
     * consumed, since an unloaded or arriving hive may have none; every other purchase check still applies.
     */
    private static boolean abstractWorkerBirth(HiveLocation location, LineageFactionData lineage, TagKey<EntityType<?>> caste) {
        var outputType = CasteResolver.entityTypeForCaste(lineage.variant(), caste);

        if (outputType == null) {
            return false;
        }

        if (
            outputType.is(AlienEntityTypeTags.RUNNERS)
                && CastePopulation.countCaste(location, AlienEntityTypeTags.RUNNERS) >= runnerCapFor(location)
        ) {
            return false;
        }

        var purchase = HiveUnitPurchaseRegistry.forOutputEntity(outputType);

        if (purchase == null) {
            return false;
        }

        if (IrradiatedHiveRules.isIrradiated(location) && !IrradiatedHiveRules.allowsPurchase(purchase)) {
            return false;
        }

        if (!location.localReserves().accepts(outputType)) {
            return false;
        }

        var cost = biomassCost(purchase, location);

        if (location.biomass() < cost) {
            return false;
        }

        location.setBiomass(location.biomass() - cost);
        location.localReserves().tryAdd(outputType, 1);
        return true;
    }

    /** {@return whether a founder convoy carrying a queen is heading for this hive} */
    private static boolean founderQueenEnRoute(LineageFactionData lineage, HiveLocation location) {
        for (var convoy : lineage.convoys()) {
            if (
                convoy instanceof com.alien.common.gameplay.hive.convoy.Convoy.Reinforcement reinforcement
                    && location.id().equals(reinforcement.destinationLocationId())
            ) {
                for (var type : reinforcement.composition().getAvailableEntityTypes()) {
                    if (type.is(AlienEntityTypeTags.QUEENS) && reinforcement.composition().getCount(type) > 0) {
                        return true;
                    }
                }
            }
        }

        return false;
    }

    private static boolean tryFillPopulation(
        MinecraftServer server,
        HiveLocation location,
        LineageFactionData lineage,
        Map<TagKey<EntityType<?>>, Integer> pop,
        int chunks,
        int totalPop
    ) {
        var ordered = populationFillOrder(pop, chunks);
        for (var caste : ordered) {
            // Basic production rolls 1-in-6 for a spitter and 1-in-6 for a predalien; if the substitute can't commit,
            // the intended caste still gets its normal attempt.
            var substituted = rollCasteSubstitution(server, caste);
            if (
                substituted != caste
                    && tryCommitCaste(server, location, lineage, substituted, totalPop, PurchasePopulationMode.NET_GAIN)
            ) {
                return true;
            }
            if (tryCommitCaste(server, location, lineage, caste, totalPop, PurchasePopulationMode.NET_GAIN)) {
                return true;
            }
        }
        return false;
    }

    private static ArrayList<TagKey<EntityType<?>>> populationFillOrder(
        Map<TagKey<EntityType<?>>, Integer> pop,
        int chunks
    ) {
        var ordered = new ArrayList<TagKey<EntityType<?>>>();
        var drones = pop.getOrDefault(AlienEntityTypeTags.DRONES, 0);
        var runners = pop.getOrDefault(AlienEntityTypeTags.RUNNERS, 0);
        var runnerBaseline = 1 + chunks / 4;

        // Early growth interleaves runners and drones 2:1 so the runner baseline can't take every purchase.
        if (runners < runnerBaseline && runners <= (drones + 1) * 2) {
            ordered.add(AlienEntityTypeTags.RUNNERS);
        }

        if (drones <= runners) {
            addIfMissing(ordered, AlienEntityTypeTags.DRONES);
            addIfMissing(ordered, AlienEntityTypeTags.RUNNERS);
        } else {
            addIfMissing(ordered, AlienEntityTypeTags.RUNNERS);
            addIfMissing(ordered, AlienEntityTypeTags.DRONES);
        }

        for (var caste : POPULATION_FILL_CASTES) {
            addIfMissing(ordered, caste);
        }
        return ordered;
    }

    private static void addIfMissing(ArrayList<TagKey<EntityType<?>>> list, TagKey<EntityType<?>> caste) {
        if (!list.contains(caste)) {
            list.add(caste);
        }
    }

    /**
     * How many runners this location may hold: half its worker ceiling, so drones (who take the losses) keep a
     * majority.
     */
    public static int runnerCapFor(HiveLocation location) {
        return Math.max(1, memberCapFor(location) / 2);
    }

    /**
     * This location's worker ceiling: {@link #MEMBER_CAP}, scaled by {@code EmpressCaps} under empress influence. Not
     * the same as {@code population=X/Y} from {@code /hive}; both can stop production, this one usually does.
     */
    public static int memberCapFor(HiveLocation location) {
        return com.alien.common.gameplay.hive.empress.EmpressCaps.scale(location, MEMBER_CAP);
    }

    /**
     * The number {@link #memberCapFor} is measured against: workers only. Soldiers, spitters and the scourge tier have
     * their own caps; the queen, the founding retinue (1 praetorian + 2 drones) and the carve crew are exempt. Public
     * so {@code /hive inspect_settlement} reports it without restating the formula.
     */
    public static int workingAdults(HiveLocation location, Map<TagKey<EntityType<?>>, Integer> pop) {
        var totalPop = pop.values().stream().mapToInt(Integer::intValue).sum();
        var retinueAllowance = Math.min(1, pop.getOrDefault(AlienEntityTypeTags.PRAETORIANS, 0))
            + Math.min(2, pop.getOrDefault(AlienEntityTypeTags.DRONES, 0));
        // Reserve-materialized carve crew doesn't count while assigned to the active site; it folds back into reserves.
        var carveCrewAllowance = location.activeCarveSite() != null
            ? location.activeCarveSite().materializedWorkerCount()
            : 0;
        return totalPop
            - pop.getOrDefault(AlienEntityTypeTags.QUEENS, 0)
            - militaryPopulation(pop)
            - retinueAllowance
            - carveCrewAllowance;
    }

    /** Everything outside the worker member cap: the standing army, spitters and the scourge tier. */
    private static int militaryPopulation(Map<TagKey<EntityType<?>>, Integer> pop) {
        var total = 0;
        for (var tag : MILITARY_CASTES) {
            total += pop.getOrDefault(tag, 0);
        }
        return total;
    }

    private static boolean tryBalanceComposition(
        MinecraftServer server,
        HiveLocation location,
        LineageFactionData lineage,
        Map<TagKey<EntityType<?>>, Integer> pop,
        int chunks,
        int totalPop
    ) {
        var deficits = computeDeficits(pop, chunks, totalPop);
        if (deficits.isEmpty()) {
            return false;
        }

        var candidates = new ArrayList<TagKey<EntityType<?>>>();
        for (var caste : CastePopulation.TRACKED_CASTES) {
            if (deficits.getOrDefault(caste, 0) > 0) {
                candidates.add(caste);
            }
        }
        candidates.sort((left, right) -> Integer.compare(deficits.get(right), deficits.get(left)));
        promoteCrusherIfDue(location, candidates);

        for (var caste : candidates) {
            if (tryCommitCaste(server, location, lineage, caste, totalPop, PurchasePopulationMode.NEUTRAL)) {
                recordAlternation(location, caste);
                return true;
            }
        }
        return false;
    }

    /**
     * Moves the crusher to the head of the queue after {@link #CHRYSALISES_PER_CRUSHER} chrysalises, since both are
     * promoted from prowlers and deficit order would let chrysalises take them all. Only reorders: the crusher still
     * needs a deficit and its own conditions.
     */
    private static void promoteCrusherIfDue(HiveLocation location, ArrayList<TagKey<EntityType<?>>> candidates) {
        if (CHRYSALISES_SINCE_CRUSHER.getOrDefault(location.id(), 0) < CHRYSALISES_PER_CRUSHER) {
            return;
        }

        if (candidates.remove(AlienEntityTypeTags.CRUSHERS)) {
            candidates.add(0, AlienEntityTypeTags.CRUSHERS);
        }
    }

    /** Counts chrysalises toward the next crusher, and clears the debt when a crusher is actually bought. */
    private static void recordAlternation(HiveLocation location, TagKey<EntityType<?>> caste) {
        if (caste.equals(AlienEntityTypeTags.CRUSHERS)) {
            CHRYSALISES_SINCE_CRUSHER.remove(location.id());
        } else if (caste.equals(AlienEntityTypeTags.CHRYSALISES)) {
            CHRYSALISES_SINCE_CRUSHER.merge(location.id(), 1, Integer::sum);
        }
    }

    /**
     * Basic production (drones, runners) can come out as something else: one d6, 0 a spitter, 1 a predalien, 2-5 the
     * intended caste. This roll is the only source of spitters and hive-grown predaliens; neither has a deficit entry.
     */
    private static TagKey<EntityType<?>> rollCasteSubstitution(MinecraftServer server, TagKey<EntityType<?>> caste) {
        if (caste != AlienEntityTypeTags.DRONES && caste != AlienEntityTypeTags.RUNNERS) {
            return caste;
        }

        return switch (server.overworld().getRandom().nextInt(6)) {
            case 0 -> AlienEntityTypeTags.SPITTERS;
            case 1 -> hivesMayBreedPredaliens(server) ? AlienEntityTypeTags.PREDALIENS : caste;
            default -> caste;
        };
    }

    /**
     * Hive-grown predaliens need both the gamerule (off by default) and AVP: Predator installed.
     */
    private static boolean hivesMayBreedPredaliens(MinecraftServer server) {
        return AVPPredator.MOD.isLoaded()
            && server.getGameRules().getBoolean(AlienGameRules.AVP_ALIEN_HIVES_BREED_PREDALIENS);
    }

    private static boolean tryCommitCaste(
        MinecraftServer server,
        HiveLocation location,
        LineageFactionData lineage,
        TagKey<EntityType<?>> caste,
        int totalPop,
        PurchasePopulationMode populationMode
    ) {
        // While the carve site is starved, caste purchases stand aside so biomass finishes the build. Defense, laying
        // and resin spread are not gated, and hunting parties earn the way out.
        if (location.isConstructionStarved()) {
            return false;
        }

        var outputType = CasteResolver.entityTypeForCaste(lineage.variant(), caste);
        if (outputType == null) {
            return false;
        }
        // One harbinger per raid chamber (IrradiatedHiveRules.harbingerCap); one away on a raid still occupies its
        // chamber.
        if (
            outputType.is(AlienEntityTypeTags.HARBINGERS)
                && (CastePopulation.countCaste(location, AlienEntityTypeTags.HARBINGERS) >= IrradiatedHiveRules.harbingerCap(location)
                    || hasHarbingerAwayInRaid(location, lineage))
        ) {
            return false;
        }

        // Runners are capped at half the worker ceiling, so there is always room for drones. Drones do the dangerous
        // work and die faster, so without this a hive drifts runner-heavy. A ceiling, not a split: drones may still
        // take the whole cap. Scales with empress influence like the worker cap.
        if (
            outputType.is(AlienEntityTypeTags.RUNNERS)
                && CastePopulation.countCaste(location, AlienEntityTypeTags.RUNNERS) >= runnerCapFor(location)
        ) {
            return false;
        }

        var purchase = HiveUnitPurchaseRegistry.forOutputEntity(outputType);
        if (purchase == null) {
            return false;
        }

        var netPopulationChange = netPopulationChange(purchase);
        if (!populationMode.matches(netPopulationChange)) {
            return false;
        }

        if (!conditionsHold(purchase, location, totalPop)) {
            return false;
        }

        var irradiated = IrradiatedHiveRules.isIrradiated(location);

        // A converted hive can't make anyone new, only promote; see IrradiatedHiveRules.
        if (irradiated && !IrradiatedHiveRules.allowsPurchase(purchase)) {
            return false;
        }

        // Every promotion costs a flat biomass + jelly; an irradiated hive keeps its merged pool in royalJelly. A
        // breakaway lineage in its schism grace pays no biomass, only jelly, so a lone new hive can raise troops for
        // its war.
        var schismGrace = isInSchismGrace(server, location);
        var biomassCost = schismGrace
            ? 0
            : irradiated ? IrradiatedHiveRules.PROMOTION_BIOMASS_COST : biomassCost(purchase, location);
        var jellyCost = irradiated ? IrradiatedHiveRules.PROMOTION_JELLY_COST : purchase.royalJelly();
        var scourgeCost = irradiated ? 0 : purchase.scourgeJelly();

        // Vats are the hive's savings: tap them only when the bank alone can't cover the jelly cost, and only once the
        // purchase is certain. Until then they are only counted. An irradiated hive's vats are loot rather than
        // savings, so only its bank counts (gated inside JellyVatDisplay).
        var vatLevel = server.getLevel(location.dimension());
        if (
            location.biomass() < biomassCost
                || vatLevel == null && (location.royalJelly() < jellyCost || location.scourgeJelly() < scourgeCost)
                || vatLevel != null && (!JellyVatDisplay.canCover(
                    vatLevel,
                    location,
                    jellyCost,
                    com.alien.common.gameplay.block.jelly.JellyType.ROYAL
                )
                    || !JellyVatDisplay.canCover(vatLevel, location, scourgeCost, com.alien.common.gameplay.block.jelly.JellyType.SCOURGE))
        ) {
            return false;
        }

        // Confirm the concrete input entity reserves cover the purchase.
        var inputTypes = new ArrayList<EntityType<?>>(purchase.inputEntities().size());
        for (var input : purchase.inputEntities()) {
            var type = input.entity();
            // In a queenless hive, stored nursery eggs back the ovomorph reserve when it runs short (EggStock does
            // nothing while a queen lays). Irradiated hives have no egg pipeline, and allowsPurchase already refused
            // ovomorph inputs there.
            if (!irradiated) {
                EggStock.coverInputShortfall(server, location, type, input.count());
            }
            if (location.localReserves().getCount(type) < input.count()) {
                return false;
            }
            inputTypes.add(type);
        }

        if (!location.localReserves().accepts(purchase.outputEntity())) {
            return false;
        }

        // Every other gate passed: draw any jelly shortfall from the vats now, then confirm it is in the bank.
        JellyVatDisplay.coverShortfall(server, location, jellyCost);
        JellyVatDisplay.coverScourgeShortfall(server, location, scourgeCost);
        if (location.royalJelly() < jellyCost || location.scourgeJelly() < scourgeCost) {
            return false;
        }

        // All gates pass: commit.
        location.setBiomass(location.biomass() - biomassCost);
        location.setRoyalJelly(location.royalJelly() - jellyCost);
        location.setScourgeJelly(location.scourgeJelly() - scourgeCost);

        for (var i = 0; i < purchase.inputEntities().size(); i++) {
            var count = purchase.inputEntities().get(i).count();
            location.localReserves().consume(inputTypes.get(i), count);
        }
        location.localReserves().tryAdd(purchase.outputEntity(), 1);
        return true;
    }

    /** Whether this hive's lineage is inside its breakaway grace window. */
    private static boolean isInSchismGrace(MinecraftServer server, HiveLocation location) {
        var faction = Alien.MOD.factions().get(location.lineageFactionId());
        return faction != null
            && faction.data() instanceof com.alien.common.gameplay.hive.faction.LineageFactionData lineage
            && lineage.isInSchismGrace(server.overworld().getGameTime());
    }

    private static int biomassCost(HiveUnitPurchase purchase, HiveLocation location) {
        var baseCost = Math.max(0, purchase.biomass());
        if (baseCost == 0) {
            return 0;
        }
        var outputCount = CastePopulation.countEntity(location, purchase.outputEntity());
        var scaledCost = baseCost + outputCount * (baseCost * purchase.populationBiomassCostScale());
        return Math.max(baseCost, (int) Math.ceil(scaledCost));
    }

    private static boolean hasHarbingerAwayInRaid(HiveLocation location, LineageFactionData lineage) {
        for (var convoy : lineage.convoys()) {
            if (!(convoy instanceof Convoy.Raid raid) || !raid.sourceLocationId().equals(location.id())) {
                continue;
            }
            if (raid.composition().getCountMatching(type -> type.is(AlienEntityTypeTags.HARBINGERS)) > 0) {
                return true;
            }
            if (raid.materializedCountMatching(type -> type.is(AlienEntityTypeTags.HARBINGERS)) > 0) {
                return true;
            }
        }
        return false;
    }

    private static int netPopulationChange(HiveUnitPurchase purchase) {
        var inputs = 0;
        for (var input : purchase.inputEntities()) {
            // Eggs are stock, not population: consuming one to make an adult is a net gain. Without this the fill path
            // (net-gain only) could never buy a basic unit.
            if (input.entity().is(AlienEntityTypeTags.OVOMORPHS)) {
                continue;
            }
            inputs += input.count();
        }
        return 1 - inputs;
    }

    private static Map<TagKey<EntityType<?>>, Integer> computeDeficits(
        Map<TagKey<EntityType<?>>, Integer> pop,
        int chunks,
        int totalPop
    ) {
        var drone = pop.getOrDefault(AlienEntityTypeTags.DRONES, 0);
        var runner = pop.getOrDefault(AlienEntityTypeTags.RUNNERS, 0);
        var warrior = pop.getOrDefault(AlienEntityTypeTags.WARRIORS, 0);
        var prowler = pop.getOrDefault(AlienEntityTypeTags.PROWLERS, 0);
        var praetorian = pop.getOrDefault(AlienEntityTypeTags.PRAETORIANS, 0);
        var crusher = pop.getOrDefault(AlienEntityTypeTags.CRUSHERS, 0);
        var ravager = pop.getOrDefault(AlienEntityTypeTags.RAVAGERS, 0);
        var harbinger = pop.getOrDefault(AlienEntityTypeTags.HARBINGERS, 0);

        var desired = new LinkedHashMap<TagKey<EntityType<?>>, Integer>();
        desired.put(AlienEntityTypeTags.DRONES, Math.max(drone, warrior));
        desired.put(AlienEntityTypeTags.WARRIORS, Math.max(drone, warrior));
        desired.put(AlienEntityTypeTags.RUNNERS, Math.max(runner, 1 + chunks / 4));
        desired.put(AlienEntityTypeTags.PROWLERS, Math.max(prowler, runner / 4));
        desired.put(AlienEntityTypeTags.PRAETORIANS, warrior / 12);
        desired.put(AlienEntityTypeTags.CRUSHERS, runner / 12);
        desired.put(AlienEntityTypeTags.RAVAGERS, warrior / 8);
        // The rest of the scourge tier, capped in the purchase files (burster 40, razor claw 20, chrysalis 20, carrier
        // 10). Their harbinger>=1 condition still gates when they can commit.
        desired.put(AlienEntityTypeTags.BURSTERS, runner / 4);
        desired.put(AlienEntityTypeTags.RAZOR_CLAWS, runner / 8);
        desired.put(AlienEntityTypeTags.CHRYSALISES, prowler / 3);
        desired.put(AlienEntityTypeTags.CARRIERS, drone / 10);
        desired.put(AlienEntityTypeTags.HARBINGERS, totalPop >= 100 && harbinger == 0 ? 1 : 0);

        var deficits = new LinkedHashMap<TagKey<EntityType<?>>, Integer>();
        for (var entry : desired.entrySet()) {
            var current = pop.getOrDefault(entry.getKey(), 0);
            var d = entry.getValue() - current;
            if (d > 0) {
                deficits.put(entry.getKey(), d);
            }
        }
        return deficits;
    }

    private static boolean conditionsHold(
        HiveUnitPurchase purchase,
        HiveLocation location,
        int totalPop
    ) {
        for (var condition : purchase.conditions()) {
            switch (condition) {
                case HiveUnitPurchaseCondition.MinPopulation min -> {
                    if (totalPop < min.value()) {
                        return false;
                    }
                }
                case HiveUnitPurchaseCondition.MinEntityCountInLocation min -> {
                    var current = CastePopulation.countEntity(location, min.entity());
                    if (current < min.value()) {
                        return false;
                    }
                }
                case HiveUnitPurchaseCondition.MaxEntityCountInLocation max -> {
                    // Every per-caste ceiling passes through here, so an empress scales the whole army. The harbinger
                    // is capped by MaxPerRaidChamber below instead.
                    var current = CastePopulation.countEntity(location, max.entity());
                    if (current >= com.alien.common.gameplay.hive.empress.EmpressCaps.scale(location, max.value())) {
                        return false;
                    }
                }
                case HiveUnitPurchaseCondition.MaxPerRaidChamber perChamber -> {
                    // One harbinger per raid chamber; only an empress-influenced hive can build a second.
                    var chambers = com.alien.common.gameplay.hive.structure.HiveRouter.countRoomsOfType(
                        location,
                        RAID_CHAMBER_ROOM_TYPE
                    );
                    var current = CastePopulation.countEntity(location, perChamber.entity());
                    if (current >= Math.max(1, chambers)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private enum PurchasePopulationMode {

        NET_GAIN {

            @Override
            boolean matches(int netPopulationChange) {
                return netPopulationChange > 0;
            }
        },
        NEUTRAL {

            @Override
            boolean matches(int netPopulationChange) {
                return netPopulationChange == 0;
            }
        };

        abstract boolean matches(int netPopulationChange);
    }
}
