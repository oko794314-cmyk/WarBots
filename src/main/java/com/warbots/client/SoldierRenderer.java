package com.warbots.client;

import com.warbots.WarBots;
import com.warbots.soldier.Side;
import com.warbots.soldier.SoldierEntity;

import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.resources.ResourceLocation;

/**
 * Скіни: assets/warbots/textures/entity/soldier/blue_0.png ... red_5.png.
 * Можна замінити своїми скінами 64x64 (звичайний «широкий» скін гравця) через ресурспак.
 */
public class SoldierRenderer extends HumanoidMobRenderer<SoldierEntity, SoldierModel> {
    private static final ResourceLocation[][] TEXTURES = new ResourceLocation[2][SoldierEntity.SKINS_PER_SIDE];

    static {
        for (Side side : Side.values()) {
            for (int i = 0; i < SoldierEntity.SKINS_PER_SIDE; i++) {
                String name = side == Side.BLUE ? "blue_" : "red_";
                TEXTURES[side.ordinal()][i] = ResourceLocation.fromNamespaceAndPath(WarBots.MODID, "textures/entity/soldier/" + name + i + ".png");
            }
        }
    }

    public SoldierRenderer(EntityRendererProvider.Context context) {
        super(context, new SoldierModel(context.bakeLayer(ModelLayers.PLAYER)), 0.5F);
    }

    @Override
    public ResourceLocation getTextureLocation(SoldierEntity entity) {
        int skin = Math.floorMod(entity.getSkin(), SoldierEntity.SKINS_PER_SIDE);
        return TEXTURES[entity.getSide().ordinal()][skin];
    }
}
