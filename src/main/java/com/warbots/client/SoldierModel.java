package com.warbots.client;

import com.warbots.soldier.SoldierEntity;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;

/** Модель гравця (скін 64x64): присідає і тримає зброю двома руками, коли цілиться. */
public class SoldierModel extends PlayerModel<SoldierEntity> {
    public SoldierModel(ModelPart root) {
        super(root, false);
    }

    @Override
    public void setupAnim(SoldierEntity entity, float limbSwing, float limbSwingAmount, float ageInTicks, float netHeadYaw, float headPitch) {
        this.crouching = entity.isCrouching();
        if (entity.getMainHandItem().isEmpty()) {
            this.rightArmPose = HumanoidModel.ArmPose.EMPTY;
        } else if (entity.isAimingWeapon() && !entity.isReloading()) {
            this.rightArmPose = HumanoidModel.ArmPose.CROSSBOW_HOLD;
        } else {
            this.rightArmPose = HumanoidModel.ArmPose.ITEM;
        }
        this.leftArmPose = HumanoidModel.ArmPose.EMPTY;
        super.setupAnim(entity, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch);
    }
}
