package com.sandrone.scorchwing.client;

import java.io.IOException;
import java.util.Objects;
import javax.imageio.ImageIO;
import org.joml.Matrix4f;

/** Check both texture maps, optional shield mask, and sample each joint every quarter tick. */
public final class RosterRigTest {
    private final ScorchwingRig rig;
    private final String id;

    public RosterRigTest(String id) throws IOException {
        this.id=id;
        String root="/assets/cs2scorchwing/";
        rig=new ScorchwingRig(Objects.requireNonNull(getClass().getResourceAsStream(root+"models/entity/"+id+".bin.gz")));
        int shield=0, light=0;
        for(var j:rig.joints){
            if(j.shield)shield+=j.faces.length;
            light+=j.glowFloats;
        }
        if((shield>0)!=id.equals("bulwark")||light==0)throw new AssertionError(id);
        for(var suffix:new String[]{".png","_emissive.png"}){
            try(var stream=getClass().getResourceAsStream(root+"textures/entity/"+id+suffix)){
                var img=ImageIO.read(Objects.requireNonNull(stream));
                if(img.getWidth()!=512||img.getHeight()!=512)throw new AssertionError(id+suffix);
            }
        }
    }

    public int check(String clip,int ticks){
        if(Math.abs(rig.duration(clip)*20-ticks)>.001)throw new AssertionError(id+" "+clip+" has different client and server lengths");
        var root=new Matrix4f();
        for(int i=0;i<=ticks*4;i++){
            rig.pose(clip,i/80f,root);
            for(var joint:rig.joints){
                if(!joint.world.isFinite()||!joint.normals.isFinite()||joint.world.determinant()<=0)
                    throw new AssertionError(id+" "+clip+" frame "+i);
            }
        }
        return ticks*4+1;
    }
}
