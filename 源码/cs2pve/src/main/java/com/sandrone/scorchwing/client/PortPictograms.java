package com.sandrone.scorchwing.client;

import net.minecraft.client.gui.GuiGraphics;

/** Original, low-resolution side views. Icons still work if a client lacks a gun pack. */
final class PortPictograms {
    private static final int BLACK=0xff0a131b, STEEL=0xff89a6b7, LIT=0xffc9dce2, DARK=0xff466375;
    private static final int SAND=0xffdbab6b, OAK=0xffbd7749, GLASS=0xff52dac7, OLIVE=0xff8caf98;
    private PortPictograms() {}

    private static void r(GuiGraphics g,int x,int y,int w,int h,int c) {
        g.fill(x,y,x+w,y+h,c);
    }

    static void gun(GuiGraphics g,String id,int x,int y,float scale) {
        var pose=g.pose();
        pose.pushPose();
        pose.translate(x,y,0);
        pose.scale(scale,scale,1);
        // A 40 x 16 pixel canvas. Group by mechanism, not by ammunition.
        switch(id) {
            case "scar_full" -> {
                stock(g,1,11,SAND);
                action(g,12,18,SAND);
                barrel(g,30,8);
                r(g,34,6,5,3,DARK);r(g,35,6,4,1,STEEL);
                r(g,14,3,5,3,BLACK);r(g,15,2,3,1,DARK);r(g,17,3,1,2,GLASS);
                mag(g,19,9,4,5,STEEL);
                r(g,28,4,1,2,STEEL);r(g,24,9,2,4,DARK);
            }
            case "qbz191" -> {
                stock(g,1,11,STEEL);
                action(g,12,19,STEEL);
                barrel(g,31,7);
                r(g,13,4,13,1,DARK);r(g,15,3,5,1,STEEL);r(g,19,3,1,1,GLASS);
                mag(g,18,9,4,6,DARK);r(g,21,13,2,2,DARK);
                r(g,29,4,1,2,STEEL);r(g,25,8,5,1,LIT);
            }
            case "aug" -> {
                r(g,2,6,11,5,OLIVE);r(g,2,10,5,2,DARK);r(g,1,6,2,6,DARK);
                action(g,12,15,OLIVE);barrel(g,27,11);
                mag(g,8,10,4,5,DARK);r(g,16,10,4,1,OLIVE);r(g,19,9,1,2,OLIVE);
                r(g,21,9,2,5,STEEL);r(g,22,12,2,2,DARK);
                r(g,13,4,2,2,OLIVE);r(g,17,4,2,2,OLIVE);
                scope(g,11,10);
            }
            case "fnfal" -> {
                stock(g,0,10,OAK);
                action(g,10,12,STEEL);barrel(g,29,10);
                r(g,21,5,9,4,OAK);r(g,21,5,9,1,SAND);r(g,22,7,6,1,DARK);
                r(g,31,4,1,3,STEEL);mag(g,17,9,5,5,DARK);
                r(g,11,4,2,1,LIT);
            }
            case "mp5" -> {
                stock(g,3,8,DARK);action(g,11,14,STEEL);barrel(g,30,6);
                mag(g,17,9,3,6,DARK);r(g,19,13,2,2,STEEL);
                r(g,21,6,10,3,DARK);r(g,26,5,5,1,STEEL);
                r(g,29,3,1,3,LIT);r(g,11,4,2,1,STEEL);r(g,23,9,4,1,DARK);
            }
            case "p90" -> {
                r(g,4,6,25,4,OLIVE);r(g,4,10,17,3,OLIVE);r(g,4,12,6,2,DARK);
                r(g,9,9,8,2,BLACK);r(g,19,9,5,3,DARK);r(g,20,9,2,2,BLACK);
                r(g,10,5,20,2,SAND);r(g,12,5,16,1,LIT);
                r(g,19,4,10,1,DARK);r(g,21,2,6,2,STEEL);r(g,25,2,1,2,GLASS);
                r(g,25,9,5,3,OLIVE);barrel(g,29,6);
            }
            case "vector" -> {
                r(g,2,6,10,1,DARK);r(g,2,7,2,5,STEEL);r(g,3,9,6,1,DARK);
                action(g,11,16,SAND);barrel(g,26,8);r(g,29,6,6,3,STEEL);
                r(g,18,8,7,5,SAND);r(g,16,10,5,2,SAND);r(g,20,13,4,3,DARK);
                r(g,21,13,1,3,STEEL);r(g,20,9,3,2,DARK);r(g,15,3,5,2,STEEL);
                r(g,18,3,1,2,GLASS);
            }
            case "xm1014" -> {
                stock(g,0,10,DARK);action(g,10,10,STEEL);
                r(g,19,5,20,2,LIT);r(g,20,7,16,2,DARK);r(g,20,7,10,3,OLIVE);
                for(int i=22;i<30;i+=2)r(g,i,7,1,2,DARK);
                r(g,37,4,1,1,SAND);r(g,14,6,4,1,BLACK);
            }
            case "spas12" -> {
                stock(g,1,9,DARK);action(g,10,10,STEEL);barrel(g,20,18);
                r(g,19,7,15,3,DARK);r(g,10,4,22,2,STEEL);r(g,37,4,1,2,LIT);
                for(int i=21;i<32;i+=3)r(g,i,5,2,1,BLACK);
                mag(g,12,9,3,5,DARK);
            }
            case "mk14" -> {
                stock(g,1,10,DARK);action(g,11,17,STEEL);barrel(g,27,12);
                r(g,19,6,10,3,OLIVE);mag(g,15,9,5,6,DARK);scope(g,11,11);
                r(g,11,10,2,4,BLACK);r(g,35,5,1,2,LIT);
            }
            case "rsc1917" -> {
                stock(g,0,11,OAK);
                r(g,10,6,19,4,OAK);r(g,11,5,10,2,STEEL);
                r(g,20,5,11,1,SAND);r(g,22,6,8,2,DARK);barrel(g,29,10);
                mag(g,16,10,6,2,STEEL);r(g,13,4,3,1,DARK);
                r(g,34,5,1,2,LIT);r(g,11,10,4,1,DARK);
            }
            case "awm" -> {
                stock(g,0,11,OLIVE);action(g,11,15,OLIVE);barrel(g,25,14);
                r(g,13,4,9,1,DARK);scope(g,9,16);r(g,14,0,3,2,STEEL);
                mag(g,17,9,4,4,DARK);
                r(g,23,9,1,2,DARK);r(g,22,11,1,2,STEEL);r(g,21,13,1,2,STEEL);
                r(g,37,6,3,3,DARK);r(g,38,6,1,3,STEEL);
            }
            case "lewis" -> {
                stock(g,0,10,OAK);action(g,10,12,STEEL);
                r(g,9,3,14,2,DARK);r(g,10,2,12,2,LIT);r(g,14,1,4,1,STEEL);
                r(g,21,5,16,4,STEEL);r(g,21,5,16,1,LIT);r(g,36,4,2,6,DARK);
                r(g,38,6,2,2,LIT);r(g,11,9,3,4,OAK);
                for(int i=22;i<36;i+=3)r(g,i,6,1,3,DARK);
            }
            case "m249" -> {
                stock(g,0,9,DARK);action(g,9,18,STEEL);barrel(g,27,12);
                r(g,14,9,9,6,OLIVE);r(g,14,10,9,1,DARK);r(g,16,12,5,1,DARK);
                r(g,15,3,10,1,STEEL);r(g,23,4,2,1,STEEL);r(g,16,4,2,2,STEEL);
                r(g,28,8,6,1,OLIVE);r(g,31,9,1,3,STEEL);r(g,30,12,1,3,DARK);
                r(g,34,4,1,2,STEEL);r(g,14,6,4,3,SAND);
            }
            case "p320" -> pistol(g,12,14,SAND,5);
            case "cz75" -> pistol(g,11,16,OLIVE,7);
            case "deagle" -> pistol(g,9,21,LIT,6);
            default -> {
                r(g,12,7,16,1,STEEL);r(g,19,4,2,7,STEEL);
            }
        }
        pose.popPose();
    }

    private static void barrel(GuiGraphics g,int x,int length) {
        r(g,x,6,length,2,DARK);r(g,x,6,length,1,STEEL);r(g,x+length-2,5,2,3,STEEL);
    }
    private static void stock(GuiGraphics g,int x,int length,int colour) {
        r(g,x,6,length,3,colour);r(g,x+1,9,length/2,2,colour);
        r(g,x,5,2,7,DARK);r(g,x+2,6,length-2,1,LIT);
    }
    private static void action(GuiGraphics g,int x,int length,int colour) {
        r(g,x,5,length,5,colour);r(g,x,5,length,1,LIT);r(g,x+4,9,length-4,1,DARK);
        r(g,x+1,10,3,3,STEEL);r(g,x,12,3,2,DARK);r(g,x+4,6,4,2,DARK);
        for(int n=x+10;n<x+length-1;n+=2)r(g,n,7,1,1,BLACK);
    }
    private static void mag(GuiGraphics g,int x,int y,int w,int h,int colour) {
        r(g,x,y,w,h-1,colour);r(g,x+1,y+1,1,h-2,LIT);r(g,x,y+h-1,w+1,1,BLACK);
    }
    private static void scope(GuiGraphics g,int x,int width) {
        r(g,x,2,width,2,STEEL);r(g,x,1,3,3,DARK);r(g,x+width-4,1,4,3,DARK);
        r(g,x+width-2,1,2,3,GLASS);
    }
    private static void pistol(GuiGraphics g,int x,int length,int colour,int grip) {
        r(g,x,4,length,4,colour);r(g,x+1,4,length-1,1,LIT);r(g,x+1,3,2,1,DARK);
        r(g,x+length-2,3,1,1,STEEL);r(g,x+1,8,5,grip,DARK);r(g,x,11,5,grip-2,STEEL);
        r(g,x+6,10,4,1,DARK);r(g,x+9,8,1,2,DARK);r(g,x+11,7,length-11,2,STEEL);
        r(g,x+1,6,3,1,BLACK);
    }

    static void star(GuiGraphics g,int x,int y,int c) {
        r(g,x+3,y,1,2,c);r(g,x+2,y+1,3,5,c);r(g,x,y+2,7,1,c);
        r(g,x+1,y+3,5,1,c);r(g,x+1,y+5,2,2,c);r(g,x+4,y+5,2,2,c);
    }

    static void icon(GuiGraphics g,String id,int x,int y,int colour) {
        // 14 x 14 geometric silhouettes, kept independent of font glyph coverage.
        switch(id) {
            case "attack" -> {
                r(g,x+1,y+3,2,8,colour);r(g,x+11,y+3,2,8,colour);
                r(g,x+3,y+1,8,2,colour);r(g,x+3,y+11,8,2,colour);
                r(g,x+6,y,2,5,LIT);r(g,x+6,y+9,2,5,LIT);
                r(g,x,y+6,5,2,LIT);r(g,x+9,y+6,5,2,LIT);r(g,x+6,y+6,2,2,SAND);
            }
            case "ammo" -> {
                for(int i=0;i<3;i++){
                    int k=x+1+i*4;
                    r(g,k+1,y+1,1,2,LIT);r(g,k,y+3,3,2,colour);
                    r(g,k,y+6,3,5,SAND);r(g,k,y+12,3,1,colour);
                }
            }
            case "armor" -> {
                r(g,x+1,y+2,12,6,colour);r(g,x+2,y+8,10,2,colour);
                r(g,x+4,y+10,6,2,colour);r(g,x+6,y+12,2,1,colour);
                r(g,x+6,y+3,2,8,DARK);r(g,x+4,y+4,6,2,LIT);
            }
            case "kit" -> {
                r(g,x+1,y+3,12,9,colour);r(g,x+4,y+1,6,2,LIT);
                r(g,x+6,y+4,2,7,BLACK);r(g,x+3,y+6,8,2,BLACK);
            }
            case "grenade" -> {
                r(g,x+3,y+4,6,9,colour);r(g,x+2,y+6,8,5,colour);
                r(g,x+4,y+1,4,3,LIT);r(g,x+8,y+1,3,1,LIT);r(g,x+11,y+2,1,5,LIT);
                r(g,x+5,y+4,1,9,DARK);r(g,x+2,y+8,8,1,DARK);
            }
            case "ticket" -> {
                r(g,x+1,y+3,12,3,colour);r(g,x+2,y+6,10,2,colour);r(g,x+1,y+8,12,3,colour);
                r(g,x+4,y+4,1,5,BLACK);r(g,x+6,y+4,5,1,BLACK);r(g,x+6,y+7,4,1,BLACK);
            }
            case "refill" -> {
                r(g,x+1,y+7,12,5,colour);r(g,x+1,y+5,12,1,LIT);r(g,x+6,y+4,2,6,DARK);
                r(g,x+5,y+2,4,1,LIT);r(g,x+3,y+3,2,1,LIT);r(g,x+9,y+3,2,1,LIT);
            }
            case "swap","undo" -> {
                r(g,x+1,y+4,10,2,colour);r(g,x+9,y+2,2,6,colour);r(g,x+11,y+3,1,4,colour);r(g,x+12,y+4,1,2,colour);
                r(g,x+3,y+9,10,2,LIT);r(g,x+3,y+7,2,6,LIT);r(g,x+2,y+8,1,4,LIT);r(g,x+1,y+9,1,2,LIT);
                if(id.equals("undo")){r(g,x+1,y+2,11,5,BLACK);r(g,x+1,y+2,12,2,LIT);r(g,x+11,y+4,2,5,LIT);}
            }
            case "logo" -> {
                r(g,x+5,y,4,4,colour);r(g,x+6,y+4,2,8,colour);r(g,x+2,y+5,10,1,colour);
                r(g,x+4,y+10,6,2,colour);r(g,x+2,y+9,2,2,colour);r(g,x+10,y+9,2,2,colour);
                r(g,x+1,y+7,2,2,colour);r(g,x+11,y+7,2,2,colour);r(g,x+6,y+12,2,2,colour);
            }
            default -> star(g,x+4,y+3,colour);
        }
    }
}
