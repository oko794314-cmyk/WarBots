package com.warbots.item;

import java.util.List;

import com.warbots.soldier.Order;
import com.warbots.squad.SquadSpawner;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;

/**
 * «Виклик загону»: правий клік по землі.
 * Свій — 5 бійців під твоє командування. Ворожий — 6 бійців з командиром (з Shift — займуть оборону).
 */
public class SquadCallItem extends Item {
    private final boolean enemy;

    public SquadCallItem(boolean enemy, Properties properties) {
        super(properties);
        this.enemy = enemy;
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        if (!(ctx.getLevel() instanceof ServerLevel level) || !(ctx.getPlayer() instanceof ServerPlayer player)) {
            return InteractionResult.SUCCESS;
        }
        BlockPos pos = ctx.getClickedPos().relative(ctx.getClickedFace());
        if (enemy) {
            Order order = player.isShiftKeyDown() ? Order.DEFEND : Order.ASSAULT;
            SquadSpawner.spawnEnemy(level, player, pos, 6, order);
        } else {
            SquadSpawner.spawnFriendly(level, player, pos, 5);
        }
        return InteractionResult.CONSUME;
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        if (enemy) {
            tooltip.add(Component.literal("ПКМ по землі: ворожий загін іде в атаку").withStyle(ChatFormatting.GRAY));
            tooltip.add(Component.literal("Shift + ПКМ: ворог займає оборону").withStyle(ChatFormatting.GRAY));
        } else {
            tooltip.add(Component.literal("ПКМ по землі: твій загін з 5 бійців").withStyle(ChatFormatting.GRAY));
            tooltip.add(Component.literal("Команди пиши в чат: за мною, стій, вперед, в атаку...").withStyle(ChatFormatting.GRAY));
        }
    }
}
