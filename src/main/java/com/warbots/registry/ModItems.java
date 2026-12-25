package com.warbots.registry;

import com.warbots.WarBots;
import com.warbots.item.GrenadeItem;
import com.warbots.item.SquadCallItem;

import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModItems {
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(WarBots.MODID);
    public static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, WarBots.MODID);

    public static final DeferredItem<GrenadeItem> GRENADE = ITEMS.register("grenade",
            () -> new GrenadeItem(new Item.Properties().stacksTo(16)));

    public static final DeferredItem<SquadCallItem> SQUAD_CALL_FRIENDLY = ITEMS.register("squad_call_friendly",
            () -> new SquadCallItem(false, new Item.Properties().stacksTo(1)));

    public static final DeferredItem<SquadCallItem> SQUAD_CALL_ENEMY = ITEMS.register("squad_call_enemy",
            () -> new SquadCallItem(true, new Item.Properties().stacksTo(1)));

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> TAB = TABS.register("main", () -> CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.warbots"))
            .withTabsBefore(CreativeModeTabs.COMBAT)
            .icon(() -> SQUAD_CALL_FRIENDLY.get().getDefaultInstance())
            .displayItems((params, output) -> {
                output.accept(SQUAD_CALL_FRIENDLY.get());
                output.accept(SQUAD_CALL_ENEMY.get());
                output.accept(GRENADE.get());
            })
            .build());

    private ModItems() {
    }
}
