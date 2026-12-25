package com.warbots;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.warbots.event.CommonEvents;
import com.warbots.registry.ModEntities;
import com.warbots.registry.ModItems;
import com.warbots.registry.ModSounds;
import com.warbots.soldier.SoldierEntity;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;

@Mod(WarBots.MODID)
public class WarBots {
    public static final String MODID = "warbots";
    public static final Logger LOGGER = LogUtils.getLogger();

    public WarBots(IEventBus modEventBus, ModContainer modContainer) {
        ModEntities.ENTITY_TYPES.register(modEventBus);
        ModItems.ITEMS.register(modEventBus);
        ModItems.TABS.register(modEventBus);
        ModSounds.SOUNDS.register(modEventBus);

        modEventBus.addListener(WarBots::onAttributes);

        NeoForge.EVENT_BUS.addListener(CommonEvents::onServerChat);
        NeoForge.EVENT_BUS.addListener(CommonEvents::onExplosion);
        NeoForge.EVENT_BUS.addListener(CommonEvents::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(CommonEvents::onServerTick);
        NeoForge.EVENT_BUS.addListener(CommonEvents::onServerStopped);

        modContainer.registerConfig(ModConfig.Type.COMMON, WarBotsConfig.SPEC);
    }

    private static void onAttributes(EntityAttributeCreationEvent event) {
        event.put(ModEntities.SOLDIER.get(), SoldierEntity.createAttributes().build());
    }
}
