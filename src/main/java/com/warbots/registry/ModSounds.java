package com.warbots.registry;

import com.warbots.WarBots;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Звуки (поки що беруть ванільні файли, див. assets/warbots/sounds.json). */
public final class ModSounds {
    public static final DeferredRegister<SoundEvent> SOUNDS = DeferredRegister.create(Registries.SOUND_EVENT, WarBots.MODID);

    public static final DeferredHolder<SoundEvent, SoundEvent> RIFLE_SHOT = register("rifle_shot");
    public static final DeferredHolder<SoundEvent, SoundEvent> MG_SHOT = register("mg_shot");
    public static final DeferredHolder<SoundEvent, SoundEvent> SNIPER_SHOT = register("sniper_shot");
    public static final DeferredHolder<SoundEvent, SoundEvent> RELOAD = register("reload");
    public static final DeferredHolder<SoundEvent, SoundEvent> GRENADE_THROW = register("grenade_throw");

    private ModSounds() {
    }

    private static DeferredHolder<SoundEvent, SoundEvent> register(String name) {
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(WarBots.MODID, name);
        return SOUNDS.register(name, () -> SoundEvent.createVariableRangeEvent(id));
    }
}
