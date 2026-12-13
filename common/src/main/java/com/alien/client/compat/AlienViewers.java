package com.alien.client.compat;

import com.alien.Alien;
import com.blib.api.client.viewer.v1.BLibViewers;
import com.blib.api.client.viewer.v1.ViewerCategory;
import com.blib.api.client.viewer.v1.ViewerPage;
import com.blib.api.client.viewer.v1.ViewerSlot;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SpawnEggItem;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * avp_alien in JEI, REI and EMI through BLib's viewer pages, so avp_alien needs no viewer dependency of its own. Covers
 * mob and block drops (from loot tables), infections, evolution stages, world interactions (resin burning or freezing,
 * tying eggs) and info pages; infection and evolution pages are read from data, so new entries show up by themselves.
 */
public final class AlienViewers {

    public static final ResourceLocation INFECTION = ResourceLocation.fromNamespaceAndPath(Alien.MOD_ID, "infection");

    public static final ResourceLocation EVOLUTION = ResourceLocation.fromNamespaceAndPath(Alien.MOD_ID, "evolution");

    private AlienViewers() {}

    public static void register() {
        BLibViewers.registerLootDrops(Alien.MOD_ID, Alien.class);
        // The information pages (where each item comes from, how each mechanic works).
        AlienInfoPages.register();

        // Resin nodes are hive-only (give command only) and in no creative tab; this keeps them out of JEI, REI and EMI
        // too.
        BLibViewers.hide(() -> {
            var nodes = new ArrayList<ItemStack>();
            for (var name : List.of("resin_node", "aberrant_resin_node", "nether_resin_node", "irradiated_resin_node")) {
                BuiltInRegistries.ITEM.getOptional(ResourceLocation.fromNamespaceAndPath(Alien.MOD_ID, name))
                    .filter(item -> item != Items.AIR)
                    .ifPresent(item -> nodes.add(new ItemStack(item)));
            }
            return nodes;
        });

        BLibViewers.registerCategory(
            ViewerCategory.of(INFECTION, Component.literal("Infection"), () -> new ItemStack(Items.EGG))
        );
        BLibViewers.registerPages(AlienViewers::infections);

        BLibViewers.registerCategory(
            ViewerCategory.of(EVOLUTION, Component.literal("Evolution"), () -> new ItemStack(Items.TURTLE_SCUTE))
        );
        BLibViewers.registerPages(AlienViewers::evolution);

        BLibViewers.worldInteractions();
        BLibViewers.registerPages(AlienViewers::worldInteractions);

        // The music disc fragment's vanilla sources (AlienVanillaLoot), on both loaders.
        sherdInfo(
            "disc_fragment",
            List.of("alien_music_disc_1_fragment"),
            "Found in ancient city chests (15% chance, 1-3) and dungeon chests (10%, 1-2) - and in avp_human's marine chests when it is installed. Nine make the disc."
        );

        // The pottery sherds (in the ocean ruins' archaeology loot on both loaders).
        sherdInfo(
            "cold_ruin_sherds",
            List.of("ovoid_pottery_sherd", "royalty_pottery_sherd"),
            "Brush suspicious gravel in cold ocean ruins."
        );
        sherdInfo(
            "warm_ruin_sherds",
            List.of("parasite_pottery_sherd", "vector_pottery_sherd"),
            "Brush suspicious sand in warm ocean ruins."
        );
    }

    private static void sherdInfo(String id, List<String> names, String text) {
        BLibViewers.registerInfo(
            new com.blib.api.client.viewer.v1.ViewerInfo(
                ResourceLocation.fromNamespaceAndPath(Alien.MOD_ID, id),
                () -> {
                    var stacks = new ArrayList<ItemStack>();
                    for (var name : names) {
                        BuiltInRegistries.ITEM.getOptional(ResourceLocation.fromNamespaceAndPath(Alien.MOD_ID, name))
                            .filter(item -> item != Items.AIR)
                            .ifPresent(item -> stacks.add(new ItemStack(item)));
                    }
                    return stacks;
                },
                List.of(Component.literal(text))
            )
        );
    }

    // ---- World Interactions ----

    private static List<ViewerPage> worldInteractions() {
        var pages = new ArrayList<ViewerPage>();
        var world = BLibViewers.WORLD_INTERACTIONS;
        var resin = AlienBlockTagsView.items(com.alien.common.registry.tag.AlienBlockTags.RESIN, false);
        var nether = AlienBlockTagsView.items(com.alien.common.registry.tag.AlienBlockTags.NETHER_RESIN, true);

        // Burning: normal, aberrant and irradiated resin -> basalt, in its own shape. Veins and webs just burn away.
        var burnNote = Component.literal("Burns when fire touches it (fire, infernium)").withStyle(ChatFormatting.DARK_GRAY);
        addShaped(pages, world, resin, new ItemStack(Items.FLINT_AND_STEEL), "Resin burns into basalt", burnNote, true);

        // Freezing: nether resin -> netherrack, in its own shape.
        var freezeNote = Component.literal("Freezes touching powder snow (or cryo, irradiated blood)").withStyle(ChatFormatting.DARK_GRAY);
        addShaped(pages, world, nether, new ItemStack(Items.POWDER_SNOW_BUCKET), "Nether resin freezes into netherrack", freezeNote, false);

        // Tying an egg shut.
        var eggs = new ArrayList<ItemStack>();
        for (var type : BuiltInRegistries.ENTITY_TYPE) {
            var id = BuiltInRegistries.ENTITY_TYPE.getKey(type);
            if (Alien.MOD_ID.equals(id.getNamespace()) && id.getPath().contains("ovomorph")) {
                var egg = SpawnEggItem.byId(type);
                if (egg != null) {
                    eggs.add(new ItemStack(egg));
                }
            }
        }
        if (!eggs.isEmpty()) {
            var ties = new ArrayList<ItemStack>();
            ties.add(new ItemStack(Items.LEAD));
            BuiltInRegistries.ITEM.getOptional(ResourceLocation.fromNamespaceAndPath("avp_human", "titanium_capture_cord"))
                .ifPresent(cord -> ties.add(new ItemStack(cord)));
            pages.add(
                new ViewerPage(
                    world,
                    List.of(
                        ViewerSlot.of(eggs),
                        ViewerSlot.of(ties).withTooltip(Component.literal("Use it on a sleeping egg").withStyle(ChatFormatting.GOLD))
                    ),
                    List.of(ViewerSlot.of(eggs).withTooltip(Component.literal("Tied shut: it cannot open").withStyle(ChatFormatting.GOLD))),
                    List.of(
                        Component.literal("Tie an egg shut"),
                        Component.literal("A lead or capture cord on a sleeping egg").withStyle(ChatFormatting.DARK_GRAY)
                    ),
                    0
                )
            );
        }
        return pages;
    }

    /** One page per shape (full block, stairs, slab, wall): the resin of that shape -> its burnt/frozen counterpart. */
    private static void addShaped(
        List<ViewerPage> pages,
        ResourceLocation world,
        List<ItemStack> sources,
        ItemStack cause,
        String title,
        Component note,
        boolean burn
    ) {
        var groups = new java.util.LinkedHashMap<String, List<ItemStack>>();
        for (var stack : sources) {
            var block = net.minecraft.world.level.block.Block.byItem(stack.getItem());
            var shape = block instanceof net.minecraft.world.level.block.StairBlock
                ? "stairs"
                : block instanceof net.minecraft.world.level.block.SlabBlock
                    ? "slab"
                    : block instanceof net.minecraft.world.level.block.WallBlock
                        ? "wall"
                        : "full";
            groups.computeIfAbsent(shape, ignored -> new ArrayList<>()).add(stack);
        }
        for (var group : groups.entrySet()) {
            var sample = net.minecraft.world.level.block.Block.byItem(group.getValue().get(0).getItem()).defaultBlockState();
            var result = burn
                ? com.alien.common.gameplay.block.resin.BurntResin.burnt(sample)
                : com.alien.common.gameplay.block.resin.BurntResin.frozen(sample);
            var resultItem = result.getBlock().asItem();
            if (resultItem == Items.AIR) {
                continue;
            }
            pages.add(
                new ViewerPage(
                    world,
                    List.of(ViewerSlot.of(group.getValue()), ViewerSlot.of(cause)),
                    List.of(ViewerSlot.of(new ItemStack(resultItem))),
                    List.of(Component.literal(title), note),
                    0
                )
            );
        }
    }

    /** Resin block tags as items, leaving out veins and webs (they burn away rather than turning into anything). */
    private static final class AlienBlockTagsView {

        static List<ItemStack> items(net.minecraft.tags.TagKey<net.minecraft.world.level.block.Block> tag, boolean nether) {
            var stacks = new ArrayList<ItemStack>();
            var tagged = BuiltInRegistries.BLOCK.getTag(tag);
            if (tagged.isEmpty()) {
                return stacks;
            }
            for (var holder : tagged.get()) {
                var state = holder.value().defaultBlockState();
                if (
                    state.is(com.alien.common.registry.tag.AlienBlockTags.RESIN_VEINS)
                        || state.is(com.alien.common.registry.tag.AlienBlockTags.RESIN_WEBS)
                ) {
                    continue;
                }
                if (!nether && state.is(com.alien.common.registry.tag.AlienBlockTags.NETHER_RESIN)) {
                    continue;
                }
                var item = holder.value().asItem();
                if (item != Items.AIR) {
                    stacks.add(new ItemStack(item));
                }
            }
            return stacks;
        }
    }

    // ---- Evolution ----

    /** One growth stage as read from data/avp_alien/growth_stages. */
    private record Stage(
        ResourceLocation from,
        ResourceLocation to,
        JsonObject json
    ) {}

    private static List<Stage> stages() {
        var loaded = new ArrayList<Stage>();
        for (
            var json : loadedJson(
                com.alien.common.registry.GrowthStageRegistry::all,
                com.alien.common.model.lifecycle.growth.GrowthStage.CODEC
            )
        ) {
            var from = json.has("from") ? ResourceLocation.tryParse(json.get("from").getAsString()) : null;
            var to = json.has("to") ? ResourceLocation.tryParse(json.get("to").getAsString()) : null;
            if (from != null && to != null) {
                loaded.add(new Stage(from, to, json));
            }
        }
        if (!loaded.isEmpty()) {
            return loaded;
        }

        // The jar's files never change while the game runs, so they are read once per session; the viewers rebuild
        // their pages on every join and reload.
        if (jarStages != null) {
            return jarStages;
        }

        // Normally the folder is listed and only the files in it are read.
        var listed = listDataFolder("growth_stages");
        if (listed != null) {
            var found = new ArrayList<Stage>();
            for (var name : listed) {
                var json = readData("growth_stages", name);
                if (json == null) {
                    continue;
                }
                var from = json.has("from") ? ResourceLocation.tryParse(json.get("from").getAsString()) : null;
                var to = json.has("to") ? ResourceLocation.tryParse(json.get("to").getAsString()) : null;
                if (from != null && to != null) {
                    found.add(new Stage(from, to, json));
                }
            }
            jarStages = List.copyOf(found);
            return jarStages;
        }

        // Fallback when the folder can't be listed: try every pair of alien types (thousands of lookups).
        var ids = new ArrayList<ResourceLocation>();
        for (var type : BuiltInRegistries.ENTITY_TYPE) {
            var id = BuiltInRegistries.ENTITY_TYPE.getKey(type);
            if (Alien.MOD_ID.equals(id.getNamespace())) {
                ids.add(id);
            }
        }
        var stages = new ArrayList<Stage>();
        for (var from : ids) {
            for (var to : ids) {
                var json = readData("growth_stages", from.getPath() + "_to_" + to.getPath());
                if (json != null) {
                    stages.add(new Stage(from, to, json));
                }
            }
        }
        jarStages = List.copyOf(stages);
        return jarStages;
    }

    /** The growth stages read from the jar, once (see stages()). */
    private static @org.jetbrains.annotations.Nullable List<Stage> jarStages;

    /** The infection pairs found in the jar, once (see infectionsFromJar()). */
    private static @org.jetbrains.annotations.Nullable List<JsonObject> jarInfections;

    private static List<ViewerPage> evolution() {
        var stages = stages();
        var pages = new ArrayList<ViewerPage>();
        for (var stage : stages) {
            var fromEgg = egg(stage.from());
            if (fromEgg.isEmpty()) {
                continue;
            }
            if (stage.from().getPath().contains("chestburster") && stage.to().getPath().contains("adolescent")) {
                // A chestburster cocoons and the adult comes out instead of an adolescent: one page per adult it can
                // become, each with the whole wait (cocoon + that adult's growth).
                for (var adult : stages) {
                    if (adult.from().equals(stage.to()) && !adult.json().has("requirements")) {
                        var ticks = com.alien.common.gameplay.entity.living.alien.chestburster.ChestbursterCocoon.FORMED_TICKS
                            + intOf(adult.json(), "growthTimeInTicks");
                        safely(() -> evolutionPage(fromEgg, adult, ticks, "Cocoons, then the adult emerges"), pages);
                    }
                }
                continue;
            }
            safely(() -> evolutionPage(fromEgg, stage, intOf(stage.json(), "growthTimeInTicks"), null), pages);
        }
        return pages;
    }

    private static ViewerPage evolutionPage(ItemStack fromEgg, Stage stage, int ticks, String how) {
        var toEgg = egg(stage.to());
        if (toEgg.isEmpty()) {
            return null;
        }
        var json = stage.json();
        var inputs = new ArrayList<ViewerSlot>();
        inputs.add(ViewerSlot.of(fromEgg));

        String need = null;
        if (json.has("requirements")) {
            for (var requirement : json.getAsJsonArray("requirements")) {
                var object = requirement.getAsJsonObject();
                if (object.has("effect")) {
                    var effectId = ResourceLocation.tryParse(object.get("effect").getAsString());
                    var potions = potionsWith(effectId);
                    var effectName = BuiltInRegistries.MOB_EFFECT.getOptional(effectId)
                        .map(effect -> effect.getDisplayName().getString())
                        .orElse(String.valueOf(effectId));
                    need = "Needs the " + effectName + " effect";
                    if (!potions.isEmpty()) {
                        inputs.add(ViewerSlot.of(potions).withTooltip(Component.literal(need).withStyle(ChatFormatting.GOLD)));
                    }
                }
            }
        }
        if (json.has("hostTypePredicate")) {
            var hosts = hostEggs(json.get("hostTypePredicate"));
            if (!hosts.isEmpty()) {
                inputs.add(
                    ViewerSlot.of(hosts).withTooltip(Component.literal("If its host was one of these").withStyle(ChatFormatting.GOLD))
                );
            }
        }

        var outputs = new ArrayList<ViewerSlot>();
        outputs.add(ViewerSlot.of(toEgg));
        if (json.has("alternate")) {
            var alternate = egg(ResourceLocation.tryParse(json.get("alternate").getAsString()));
            if (!alternate.isEmpty()) {
                outputs.add(
                    ViewerSlot.of(alternate).withTooltip(Component.literal("Sometimes this instead").withStyle(ChatFormatting.GOLD))
                );
            }
        }

        var detail = how != null
            ? how + " - " + duration(ticks)
            : need != null
                ? need
                : ticks > 0
                    ? "Grows in " + duration(ticks)
                    : "Grows by itself";
        return new ViewerPage(
            EVOLUTION,
            inputs,
            outputs,
            List.of(
                fromEgg.getHoverName().copy().append(" -> ").append(toEgg.getHoverName()),
                Component.literal(detail).withStyle(ChatFormatting.DARK_GRAY)
            ),
            Math.max(20, ticks)
        );
    }

    /** Every potion (drink, splash, lingering) that gives this effect. */
    private static List<ItemStack> potionsWith(ResourceLocation effectId) {
        var stacks = new ArrayList<ItemStack>();
        if (effectId == null) {
            return stacks;
        }
        for (var entry : BuiltInRegistries.POTION.holders().toList()) {
            var gives = entry.value()
                .getEffects()
                .stream()
                .anyMatch(instance -> instance.getEffect().unwrapKey().map(key -> key.location().equals(effectId)).orElse(false));
            if (gives) {
                for (var bottle : List.of(Items.POTION, Items.SPLASH_POTION, Items.LINGERING_POTION)) {
                    stacks.add(net.minecraft.world.item.alchemy.PotionContents.createItemStack(bottle, entry));
                }
            }
        }
        return stacks;
    }

    private static int intOf(JsonObject json, String key) {
        return json.has(key) ? json.get(key).getAsInt() : 0;
    }

    private static ItemStack egg(ResourceLocation id) {
        if (id == null) {
            return ItemStack.EMPTY;
        }
        var egg = BuiltInRegistries.ENTITY_TYPE.getOptional(id).map(SpawnEggItem::byId).orElse(null);
        return egg == null ? ItemStack.EMPTY : new ItemStack(egg);
    }

    /**
     * One page per infection: facehugger + hosts to what grows inside. Single player uses the game's loaded infections
     * (so data-pack additions show); on a server the client has no copy, so avp_alien's own files are used.
     */
    private static List<ViewerPage> infections() {
        var pages = new ArrayList<ViewerPage>();
        for (
            var json : loadedJson(
                com.alien.common.registry.InfectionRegistry::all,
                com.alien.common.model.lifecycle.infection.Infection.CODEC
            )
        ) {
            safely(() -> page(json), pages);
        }
        if (!pages.isEmpty()) {
            return pages;
        }
        return infectionsFromJar();
    }

    private static List<ViewerPage> infectionsFromJar() {
        var parasites = new ArrayList<ResourceLocation>();
        var embryos = new ArrayList<ResourceLocation>();
        for (var type : BuiltInRegistries.ENTITY_TYPE) {
            var id = BuiltInRegistries.ENTITY_TYPE.getKey(type);
            if (Alien.MOD_ID.equals(id.getNamespace())) {
                embryos.add(id);
                if (id.getPath().contains("facehugger")) {
                    parasites.add(id);
                }
            }
        }

        // Read from the jar once per session (see stages()); the pages are rebuilt from the kept files.
        var listed = jarInfections == null ? listDataFolder("infections") : null;
        if (listed != null) {
            var found = new ArrayList<JsonObject>();
            for (var name : listed) {
                var json = read(name);
                if (json != null) {
                    found.add(json);
                }
            }
            jarInfections = List.copyOf(found);
        }
        if (jarInfections == null) {
            var found = new ArrayList<JsonObject>();
            for (var parasite : parasites) {
                for (var embryo : embryos) {
                    var json = read(parasite.getPath() + "_produces_" + embryo.getPath());
                    if (json != null) {
                        found.add(json);
                    }
                }
            }
            jarInfections = List.copyOf(found);
        }

        var pages = new ArrayList<ViewerPage>();
        for (var json : jarInfections) {
            safely(() -> page(json), pages);
        }
        return pages;
    }

    private static ViewerPage page(JsonObject json) {
        var parasite = egg(json, "parasiteType");
        var embryo = egg(json, "embryoType");
        if (parasite.isEmpty() || embryo.isEmpty()) {
            return null;
        }

        var hosts = hostEggs(json.get("hostTypePredicate"));
        var inputs = new ArrayList<ViewerSlot>();
        inputs.add(ViewerSlot.of(parasite));
        if (!hosts.isEmpty()) {
            inputs.add(ViewerSlot.of(hosts).withTooltip(Component.literal("Any of these hosts").withStyle(ChatFormatting.GOLD)));
        }

        // Every embryo bursts on the fixed timer (the data field is informational only), so show the real wait.
        var gestation = com.alien.common.util.AlienEmbryoUtil.BURST_TIME_IN_TICKS;
        return new ViewerPage(
            INFECTION,
            inputs,
            List.of(ViewerSlot.of(embryo)),
            List.of(
                parasite.getHoverName().copy().append(" + host"),
                Component.literal("Gestation: " + duration(gestation)).withStyle(ChatFormatting.DARK_GRAY)
            ),
            Math.max(20, gestation)
        );
    }

    private static ItemStack egg(JsonObject json, String key) {
        if (!json.has(key)) {
            return ItemStack.EMPTY;
        }
        var id = ResourceLocation.tryParse(json.get(key).getAsString());
        if (id == null) {
            return ItemStack.EMPTY;
        }
        var type = BuiltInRegistries.ENTITY_TYPE.getOptional(id);
        var egg = type.map(SpawnEggItem::byId).orElse(null);
        return egg == null ? ItemStack.EMPTY : new ItemStack(egg);
    }

    /**
     * The hosts a predicate names, as their spawn eggs. A predicate is one string or a list (BLib's
     * EntityTypePredicate), each an entity id or a #tag as synced to this client. Hosts with no spawn egg are left out.
     */
    private static List<ItemStack> hostEggs(@org.jetbrains.annotations.Nullable com.google.gson.JsonElement predicate) {
        var types = new LinkedHashSet<EntityType<?>>();
        if (predicate == null || predicate.isJsonNull()) {
            return List.of();
        }
        if (predicate.isJsonArray()) {
            var all = new ArrayList<ItemStack>();
            for (var each : predicate.getAsJsonArray()) {
                for (var egg : hostEggs(each)) {
                    if (all.stream().noneMatch(existing -> existing.getItem() == egg.getItem())) {
                        all.add(egg);
                    }
                }
            }
            return all;
        }
        return hostEggs(predicate.getAsString(), types);
    }

    private static List<ItemStack> hostEggs(String predicate, LinkedHashSet<EntityType<?>> types) {
        if (predicate.startsWith("#")) {
            var id = ResourceLocation.tryParse(predicate.substring(1));
            if (id != null) {
                BuiltInRegistries.ENTITY_TYPE.getTag(TagKey.create(Registries.ENTITY_TYPE, id))
                    .ifPresent(tag -> tag.forEach(holder -> types.add(holder.value())));
            }
        } else {
            var id = ResourceLocation.tryParse(predicate);
            if (id != null) {
                BuiltInRegistries.ENTITY_TYPE.getOptional(id).ifPresent(types::add);
            }
        }
        var eggs = new ArrayList<ItemStack>();
        for (var type : types) {
            var egg = SpawnEggItem.byId(type);
            if (egg != null) {
                eggs.add(new ItemStack(egg));
            }
        }
        return eggs;
    }

    private static String duration(int ticks) {
        var seconds = Math.max(0, ticks / 20);
        var minutes = seconds / 60;
        seconds %= 60;
        return minutes > 0 ? minutes + " min" + (seconds > 0 ? " " + seconds + " s" : "") : seconds + " s";
    }

    /** Builds one page; a bad entry (a data pack's typo) costs only that page and is logged, never thrown. */
    private static void safely(java.util.function.Supplier<ViewerPage> build, List<ViewerPage> into) {
        try {
            var page = build.get();
            if (page != null) {
                into.add(page);
            }
        } catch (RuntimeException exception) {
            Alien.LOGGER.warn("avp_alien viewers: skipped a page that could not be built", exception);
        }
    }

    /**
     * The game's loaded entries as JSON, in single player only (the integrated server shares this JVM); empty on a
     * server or if the copy fails mid-reload.
     */
    private static <T> List<JsonObject> loadedJson(java.util.function.Supplier<List<T>> entries, com.mojang.serialization.Codec<T> codec) {
        var out = new ArrayList<JsonObject>();
        try {
            if (net.minecraft.client.Minecraft.getInstance().getSingleplayerServer() == null) {
                return out;
            }
            for (var entry : entries.get()) {
                codec.encodeStart(com.mojang.serialization.JsonOps.INSTANCE, entry)
                    .result()
                    .filter(com.google.gson.JsonElement::isJsonObject)
                    .ifPresent(json -> out.add(json.getAsJsonObject()));
            }
        } catch (RuntimeException exception) {
            out.clear();
        }
        return out;
    }

    private static JsonObject read(String name) {
        return readData("infections", name);
    }

    /**
     * The names (without .json) of avp_alien's own files in a data folder, read from the folder listing so nothing has
     * to be guessed. Null when the folder can't be listed on this loader, and the caller falls back to probing names.
     */
    private static @org.jetbrains.annotations.Nullable java.util.Set<String> listDataFolder(String folder) {
        try {
            var names = new java.util.TreeSet<String>();
            var roots = AlienViewers.class.getClassLoader().getResources("data/" + Alien.MOD_ID + "/" + folder);
            var any = false;
            while (roots.hasMoreElements()) {
                var uri = roots.nextElement().toURI();
                java.nio.file.FileSystem opened = null;
                java.nio.file.Path dir;
                try {
                    dir = java.nio.file.Path.of(uri);
                } catch (java.nio.file.FileSystemNotFoundException notOpen) {
                    opened = java.nio.file.FileSystems.newFileSystem(uri, java.util.Map.of());
                    dir = java.nio.file.Path.of(uri);
                }
                var toClose = opened;
                try (toClose; var files = java.nio.file.Files.list(dir)) {
                    files.forEach(file -> {
                        var fileName = file.getFileName().toString();
                        if (fileName.endsWith(".json")) {
                            names.add(fileName.substring(0, fileName.length() - ".json".length()));
                        }
                    });
                }
                any = true;
            }
            return any ? names : null;
        } catch (Exception | LinkageError exception) {
            return null;
        }
    }

    private static JsonObject readData(String folder, String name) {
        var path = "/data/" + Alien.MOD_ID + "/" + folder + "/" + name + ".json";
        try (var stream = AlienViewers.class.getResourceAsStream(path)) {
            if (stream == null) {
                return null;
            }
            var json = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
            return json.isJsonObject() ? json.getAsJsonObject() : null;
        } catch (Exception exception) {
            return null;
        }
    }
}
