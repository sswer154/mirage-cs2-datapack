package com.sandrone.scorchwing;

import com.google.gson.Gson;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** A bounded request never contains an item, price, balance or target player. */
public final class ShopWire {
    private static final Gson JSON=new Gson();
    private record View(String json) implements CustomPacketPayload {
        static final Type<View> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(ScorchwingMod.MOD_ID,"shop_view"));
        static final StreamCodec<ByteBuf,View> CODEC=ByteBufCodecs.stringUtf8(24576).map(View::new,View::json);
        public Type<View> type(){return TYPE;}
    }
    private record Request(long token,String action,String a,String b) implements CustomPacketPayload {
        static final Type<Request> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(ScorchwingMod.MOD_ID,"shop_action"));
        static final StreamCodec<ByteBuf,Request> CODEC=StreamCodec.composite(
                ByteBufCodecs.VAR_LONG,Request::token,ByteBufCodecs.stringUtf8(16),Request::action,
                ByteBufCodecs.stringUtf8(32),Request::a,ByteBufCodecs.stringUtf8(32),Request::b,Request::new);
        public Type<Request> type(){return TYPE;}
    }
    private record Result(String json) implements CustomPacketPayload {
        static final Type<Result> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(ScorchwingMod.MOD_ID,"result"));
        static final StreamCodec<ByteBuf,Result> CODEC=ByteBufCodecs.stringUtf8(16384).map(Result::new,Result::json);
        public Type<Result> type(){return TYPE;}
    }
    static void register(RegisterPayloadHandlersEvent e){
        var registrar=e.registrar("9");
        registrar.playToClient(Result.TYPE,Result.CODEC,(v,ctx)->ctx.enqueueWork(()->Client.results(v.json)));
        registrar.playToServer(Request.TYPE,Request.CODEC,(r,ctx)->ctx.enqueueWork(()->{
            if(ctx.player() instanceof ServerPlayer p){
                var c=Rainport.current(p.serverLevel());
                if(c!=null)c.exchange.request(p,r.token,r.action,r.a,r.b);
            }
        }));
        registrar.playToClient(View.TYPE,View.CODEC,(v,ctx)->ctx.enqueueWork(()->Client.open(v.json)));
    }
    // Keep client symbols out of the class loaded on dedicated servers.
    private static class Client {
        static void results(String json){
            com.sandrone.scorchwing.client.PortResultScreen.receive(JSON.fromJson(json,PortResult.class));
        }
        static void open(String json){
            com.sandrone.scorchwing.client.PortShopScreen.receive(JSON.fromJson(json,ShopView.class));
        }
    }
    static void results(ServerPlayer p,PortResult result){
        if(!(p instanceof FakePlayer))PacketDistributor.sendToPlayer(p,new Result(JSON.toJson(result)));
    }
    static void show(ServerPlayer player,ShopView view){
        if(!(player instanceof FakePlayer))PacketDistributor.sendToPlayer(player,new View(JSON.toJson(view)));
    }
    public static void send(long token,String action,String a,String b){
        PacketDistributor.sendToServer(new Request(token,action,a,b));
    }
    private ShopWire(){}
}
