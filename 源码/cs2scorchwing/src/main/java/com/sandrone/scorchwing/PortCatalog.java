package com.sandrone.scorchwing;

import java.util.List;

/** Fixed presets only. Ratings are relative to the port pool, not firearm simulation values. */
final class PortCatalog {
    record Entry(String id,String name,String category,String role,String stars,String target,String tip){
        boolean secondary(){return category.equals("手枪");}
    }
    static final List<Entry> ALL=List.of(
        new Entry("scar_full","满改 SCAR-L","突击步枪","新手推荐","34334","箱巷、堆场","换弹快，近中距离容易控制。远处改用短点射。"),
        new Entry("qbz191","191 式","突击步枪","精准点射","44343","中远距离、灼翼","持续命中较稳定，适合利用开阔地对空。"),
        new Entry("aug","AUG · HP","突击步枪","清群","44323","普通感染者","对无甲目标伤害高，重甲目标优先瞄准弱点。"),
        new Entry("fnfal","FN FAL","突击步枪","精英猎杀","53233","重装、灼翼弱点","单发威力高，弹匣较小，换弹前先找掩体。"),
        new Entry("mp5","MP5A5 · 7N31","冲锋枪","救援掩护","25544","狂奔者、捕猎者","大弹匣可持续拦截，远距离需要更多命中。"),
        new Entry("p90","P90","冲锋枪","机动穿甲","25455","近距离重甲","边走边打灵活，远距离伤害衰减快。"),
        new Entry("vector","Vector","冲锋枪","贴身解围","25335","冲脸敌群","射速极高，连续射击约 2.5 秒便会耗尽弹匣。"),
        new Entry("xm1014","M1014 · 扩容","霰弹枪","近战防守","53214","箱巷、仓库","贴身爆发强。配备 2 级扩容十发弹匣，拉远后弹丸分散。"),
        new Entry("spas12","SPAS-12","霰弹枪","近距突围","54213","突进、近身敌群","半自动，初始 5 发。注意寻找逐发装填的空档。"),
        new Entry("mk14","MK14 EBR · 4 倍镜","精确射手步枪","精准连射","43342","标记者、殉爆者","15 发，默认半自动。近身可切全自动，注意后坐力。"),
        new Entry("rsc1917","RSC 1917","精确射手步枪","重型半自动","52243","中距高血量目标","5 发弹仓，瞄准头部再开火，换弹时留好退路。"),
        new Entry("awm","AWM","狙击枪","单发爆发","51152","精英、暴露弱点","多人局对非精英敌人爆头更强。拉栓时用副武器自保。"),
        new Entry("lewis","刘易斯","轻机枪","移动压制","53543","推进、重装","单发伤害高，持续压制时注意转移节奏。"),
        new Entry("m249","M249","轻机枪","阵地扫射","34541","守点、密集敌群","续航好。空仓换弹时间长，需要队友掩护。"),
        new Entry("p320","P320","手枪","均衡应急","33235","搭配 191 式、SCAR-L","中距离表现稳定。与 Vector 共用 .45 弹药。"),
        new Entry("cz75","CZ75 · 7N31","手枪","全自动自卫","25345","搭配 AWM、射手步枪","填补换弹空档。与 MP5A5 共用 9 毫米弹药。"),
        new Entry("deagle","沙漠之鹰","手枪","高威力补射","52144","搭配 M1014、Vector","补足中远距离伤害，注意有限的弹容量。")
    );
    static List<String> keys(boolean secondary){
        return ALL.stream().filter(e->e.secondary()==secondary).map(Entry::id).toList();
    }
    static String name(String id){
        if("bow".equals(id))return "训练弓";
        return ALL.stream().filter(e->e.id.equals(id)).map(Entry::name).findFirst().orElse("选择中");
    }
    static String caliber(String ammo){
        return switch(ammo){
            case "tacz:556x45" -> "5.56×45";
            case "tacz:58x42" -> "5.8×42";
            case "tacz:308" -> ".308";
            case "tacz:9mm" -> "9 mm";
            case "tacz:57x28" -> "5.7×28";
            case "tacz:45acp" -> ".45 ACP";
            case "tacz:12g" -> "12 GA";
            case "tacz:30_06" -> ".30-06";
            case "tacz:338" -> ".338";
            case "tacz:50ae" -> ".50 AE";
            default -> ammo;
        };
    }
    private PortCatalog(){}
}
