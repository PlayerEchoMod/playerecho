package io.github.noncontextual.playerecho.brain.core;

/** Pure horizontal orbit guidance. Geometry, ownership, energy and action approval belong to the host. */
public final class OrbitCourse {
    public record Course(Vec3 look,double yaw,double pitch,double radius,boolean feasible) {}
    private static final double EPS=1e-9;
    private OrbitCourse() {}

    /**
     * velocity is blocks/native tick; turn rate is radians/native tick; gap and lag are native ticks.
     * The host retains anchor, cruiseY, direction and radiusPreference for the episode, and supplies
     * the current measured velocity and real turning capability. allowedRadius is a host-approved
     * geometric limit, never inferred from a combat target or silently increased here.
     */
    public static Course course(Vec3 position,Vec3 velocity,Vec3 anchor,double cruiseY,int direction,
                                double turnRadPerNativeTick,double decisionGapNativeTicks,double turnLagNativeTicks,
                                double allowedRadius,double radiusPreference01) {
        if(!finite(position)||!finite(velocity)||!finite(anchor)||!Double.isFinite(cruiseY)
                ||direction!=1&&direction!=-1||!Double.isFinite(turnRadPerNativeTick)||turnRadPerNativeTick<=0
                ||!Double.isFinite(decisionGapNativeTicks)||decisionGapNativeTicks<=0
                ||!Double.isFinite(turnLagNativeTicks)||turnLagNativeTicks<0
                ||!Double.isFinite(allowedRadius)||allowedRadius<=0
                ||!Double.isFinite(radiusPreference01)||radiusPreference01<0||radiusPreference01>1)
            return fallback(position,velocity,cruiseY);
        double speed=Math.hypot(velocity.x(),velocity.z());
        if(!Double.isFinite(speed)||speed<=EPS)return fallback(position,velocity,cruiseY);
        double previewTicks=decisionGapNativeTicks*.5+turnLagNativeTicks;
        double previewDistance=speed*previewTicks;
        // A held course advances speed*gap before the next decision; its chord must accommodate
        // the real accumulated turn, not a one-native-tick chord reused at every LOD cadence.
        double turnRadius=speed*decisionGapNativeTicks/(2*Math.sin(Math.min(Math.PI,turnRadPerNativeTick*decisionGapNativeTicks)*.5));
        double minimum=Math.max(turnRadius,previewDistance);
        if(!Double.isFinite(minimum)||minimum<=EPS||minimum>allowedRadius)return fallback(position,velocity,cruiseY);
        double radius=minimum+(allowedRadius-minimum)*radiusPreference01;
        double dx=position.x()+velocity.x()*previewTicks-anchor.x();
        double dz=position.z()+velocity.z()*previewTicks-anchor.z();
        double distance=Math.hypot(dx,dz);
        if(!Double.isFinite(distance))return fallback(position,velocity,cruiseY);
        double rx,rz;
        if(distance<=EPS){
            // At the center choose the radial direction whose tangent matches current momentum.
            rx=direction*velocity.z()/speed;rz=-direction*velocity.x()/speed;
        }else{rx=dx/distance;rz=dz/distance;}
        double error=Math.max(-1,Math.min(1,(distance-radius)/radius));
        // Tangent plus inward/outward correction. Predicting half a sample ahead provides curvature
        // feed-forward; extra measured lag anticipates delayed LOOK instead of yaw+90 spiralling.
        double hx=-direction*rz-error*rx,hz=direction*rx-error*rz;
        double norm=Math.hypot(hx,hz);hx/=norm;hz/=norm;
        double forward=Math.min(radius,Math.max(speed*decisionGapNativeTicks,radius*.25));
        double x=position.x()+hx*forward,z=position.z()+hz*forward,dy=cruiseY-position.y();
        if(!Double.isFinite(x)||!Double.isFinite(z)||!Double.isFinite(dy))return fallback(position,velocity,cruiseY);
        double yaw=Ballistics.yawTo(hx, hz);
        double pitch=-Math.toDegrees(Math.atan2(dy,forward));
        return new Course(new Vec3(x,cruiseY,z),yaw,pitch,radius,true);
    }
    private static boolean finite(Vec3 p){return p!=null&&Double.isFinite(p.x())&&Double.isFinite(p.y())&&Double.isFinite(p.z());}
    private static Course fallback(Vec3 position,Vec3 velocity,double cruiseY){
        Vec3 p=finite(position)?position:Vec3.ZERO;
        double y=Double.isFinite(cruiseY)?cruiseY:p.y();
        double yaw=finite(velocity)?Ballistics.yawTo(velocity.x(), velocity.z()):0;
        // A finite diagnostic value, not a flight command. The host must handle feasible=false.
        return new Course(new Vec3(p.x(),y,p.z()),yaw,0,0,false);
    }
}
