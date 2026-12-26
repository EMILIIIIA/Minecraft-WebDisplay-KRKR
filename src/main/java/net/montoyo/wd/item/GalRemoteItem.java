package net.montoyo.wd.item;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.montoyo.wd.block.ScreenBlock;

public final class GalRemoteItem extends Item {
    public GalRemoteItem(){super(new Properties().stacksTo(1));}
    // An accidental creative-mode click can dismantle a whole screen.
    // Protect every tile on both sides, including when control just ended.
    @Override public boolean canAttackBlock(BlockState state,Level level,BlockPos pos,Player player){
        return !(state.getBlock() instanceof ScreenBlock)&&super.canAttackBlock(state,level,pos,player);
    }
    @Override public InteractionResultHolder<ItemStack> use(Level world,Player player,InteractionHand hand){
        if(hand!=InteractionHand.MAIN_HAND)return InteractionResultHolder.pass(player.getItemInHand(hand));
        if(world.isClientSide)net.montoyo.wd.gal.RemoteInput.toggle();
        return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand),world.isClientSide);
    }
    @Override public InteractionResult onItemUseFirst(ItemStack stack,UseOnContext ctx){
        if(ctx.getPlayer()==null||ctx.getHand()!=InteractionHand.MAIN_HAND)return InteractionResult.PASS;
        return use(ctx.getLevel(),ctx.getPlayer(),ctx.getHand()).getResult();
    }
}
