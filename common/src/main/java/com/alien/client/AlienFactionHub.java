package com.alien.client;

import com.blib.api.client.faction_hub.v1.FactionHub;
import com.blib.api.client.faction_hub.v1.FactionHubEmblem;
import com.blib.api.client.faction_hub.v1.FactionHubEntry;
import com.blib.api.client.faction_hub.v1.FactionHubInfo;
import com.blib.api.client.faction_hub.v1.FactionHubModule;
import com.blib.api.client.faction_hub.v1.FactionHubSlot;
import com.blib.api.client.faction_hub.v1.FactionHubView;
import com.blib.api.client.mod.v1.BLibClientMod;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

/**
 * Nov 29 - avp_alien's page in the faction hub (the screen itself is BLib's): the three cults, as in the approved
 * mockup. [stated] cult devotion "is tiered like yautja tiers so keep that at low innitiate"; the devotion, rites,
 * offerings and rewards pages say work in progress until those systems exist.
 */
public final class AlienFactionHub implements FactionHubModule {

    private static final List<FactionHubEntry> ENTRIES = List.of(
        new FactionHubEntry(
            "TRANSEVOLUTIONISTS",
            "TRANS-\nEVOLU-\nTIONISTS",
            FactionHubEmblem.sprite(texture("transevolutionists")),
            List.of(
                FactionHubInfo.text(
                    "We follow the black strain, the one true xenomorph, given to us by the Holy Mother. With technology we adapt, walk among the perfect organism and guide mankind past its limits."
                ),
                FactionHubInfo.section("CULT PROFILE:", "Black strain", "The Holy Mother", "Technology", "Guide mankind")
            )
        ),
        new FactionHubEntry(
            "CRIMSON BROTHERHOOD",
            "CRIMSON\nBROTHER-\nHOOD",
            FactionHubEmblem.sprite(texture("crimson_brotherhood")),
            List.of(
                FactionHubInfo.text(
                    "We follow the red strain, risen from the ashes of the first. For the Crimson Mother we spread past this world and wipe away the weak, grafting flesh to join her brood."
                ),
                FactionHubInfo.section("CULT PROFILE:", "Red strain", "The Crimson Mother", "Flesh grafting", "Cleanse the weak")
            )
        ),
        new FactionHubEntry(
            "BUGMEN",
            "BUGMEN",
            FactionHubEmblem.sprite(texture("bugmen")),
            List.of(
                FactionHubInfo.text(
                    "We follow Faust, the scientist who perfects the xenomorph beyond nature. He will free it from the queen, raise the Father in her place and unite the strains with mankind."
                ),
                FactionHubInfo.section("CULT PROFILE:", "All strains", "The Father", "The holy jelly", "Unite all kinds")
            )
        )
    );

    private static final FactionHubView OVERVIEW = new FactionHubView.Overview(
        "CULT OVERVIEW",
        "DEVOTION",
        "INITIATE",
        5,
        1,
        List.of(new FactionHubView.Stat("STATUS", "LOCKED")),
        "Devotion is locked at Initiate for now. Higher tiers are a work in progress.",
        null
    );

    private AlienFactionHub() {}

    public static void register(BLibClientMod mod) {
        FactionHub.register(mod, new AlienFactionHub());
    }

    private static ResourceLocation texture(String name) {
        return ResourceLocation.fromNamespaceAndPath("avp_alien", "textures/gui/faction_hub/" + name + ".png");
    }

    @Override
    public FactionHubSlot slot() {
        return FactionHubSlot.ALIEN;
    }

    @Override
    public String title() {
        return "CULTS";
    }

    @Override
    public List<String> tabs() {
        return List.of("CULTS", "DEVOTION", "RITES", "OFFERINGS");
    }

    @Override
    public String subtitle() {
        return "WE SPEAK FOR THE HIVE";
    }

    @Override
    public List<FactionHubEntry> entries() {
        return ENTRIES;
    }

    @Override
    public List<String> buttons() {
        return List.of("CULT OVERVIEW", "OFFERINGS", "CULT REWARDS");
    }

    @Override
    public FactionHubView view(int tab, int entry, int button) {
        return switch (tab) {
            case 1 -> FactionHubView.wip("WORK IN PROGRESS", "CULT DEVOTION", "COMING IN A LATER UPDATE");
            case 2 -> FactionHubView.wip("WORK IN PROGRESS", "CULT RITES", "COMING IN A LATER UPDATE");
            case 3 -> FactionHubView.wip("WORK IN PROGRESS", "CULT OFFERINGS", "COMING IN A LATER UPDATE");
            default -> switch (button) {
                case 0 -> OVERVIEW;
                case 1 -> FactionHubView.wip("WORK IN PROGRESS", "CULT OFFERINGS", "COMING IN A LATER UPDATE");
                case 2 -> FactionHubView.wip("WORK IN PROGRESS", "CULT REWARDS", "COMING IN A LATER UPDATE");
                default -> FactionHubView.CARDS;
            };
        };
    }
}
