package com.sandrone.cs2fairplay.mixin;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.sandrone.cs2fairplay.MatchDataAccess;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(targets = "net.minecraft.server.commands.data.EntityDataAccessor$1")
abstract class EntityDataProviderMixin {
    @Redirect(method = "access", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/commands/arguments/EntityArgument;getEntity(Lcom/mojang/brigadier/context/CommandContext;Ljava/lang/String;)Lnet/minecraft/world/entity/Entity;"))
    private Entity cs2fairplay$checkEntityDataQuery(CommandContext<CommandSourceStack> context, String argument)
            throws CommandSyntaxException {
        Entity entity = EntityArgument.getEntity(context, argument);
        MatchDataAccess.checkEntityQuery(context.getSource(), entity);
        return entity;
    }
}
