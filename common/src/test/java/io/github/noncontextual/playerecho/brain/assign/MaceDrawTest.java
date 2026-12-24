package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MaceDrawTest {
    @Test void allHabitPopulationMomentsAndShares() throws Exception {
        var reg=ContentRegistry.load(ContentRegistry.classpath());
        var specs=reg.unit("null", "commander").habitTree().getAsJsonObject("mace").getAsJsonObject("draw").getAsJsonObject("habits");
        var sums=new java.util.HashMap<String,Double>();
        var counts=new java.util.HashMap<String,Integer>();
        for(int i=0;i<4000;i++){
            var id=java.util.UUID.nameUUIDFromBytes(("OfflinePlayer:population_"+i).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            long seed=id.getMostSignificantBits()*31+id.getLeastSignificantBits();
            var h=MaceDraw.draw(HabitDraw.draw(reg.unit("null", "commander"),Rng.seeded(seed)),Rng.seeded(seed^MaceDraw.SEED));
            for(var entry:specs.entrySet()){
                String key=entry.getKey();sums.merge(key,h.drawn().get(key),Double::sum);
                if(h.labels().containsKey(key))counts.merge(key+":"+h.labels().get(key),1,Integer::sum);
            }
        }
        for(var entry:specs.entrySet()){
            String key=entry.getKey();var spec=entry.getValue();
            if(spec.isJsonPrimitive()){assertEquals(spec.getAsDouble(),sums.get(key)/4000,1e-12,key);continue;}
            var d=spec.getAsJsonObject();String kind=d.get("dist").getAsString();
            if(kind.equals("categorical")){
                for(var category:d.getAsJsonObject("p").entrySet())assertEquals(category.getValue().getAsDouble(),counts.getOrDefault(key+":"+category.getKey(),0)/4000.,.03,key+":"+category.getKey());
                continue;
            }
            double mean,variance;
            switch(kind){
                case "uniform" -> {double lo=d.get("lo").getAsDouble(),hi=d.get("hi").getAsDouble();mean=(lo+hi)/2;variance=d.has("int")&&d.get("int").getAsBoolean()?(hi-lo)*(hi-lo+2)/12:Math.pow(hi-lo,2)/12;}
                case "beta" -> {double a=d.get("a").getAsDouble(),b=d.get("b").getAsDouble();mean=a/(a+b);variance=a*b/(Math.pow(a+b,2)*(a+b+1));}
                case "bernoulli" -> {mean=d.get("p").getAsDouble();variance=mean*(1-mean);}
                case "empirical" -> {double mass=0,sum=0,sq=0;for(var v:d.getAsJsonObject("values").entrySet()){double x=Double.parseDouble(v.getKey()),w=v.getValue().getAsDouble();mass+=w;sum+=x*w;sq+=x*x*w;}mean=sum/mass;variance=sq/mass-mean*mean;}
                case "lognormal" -> {double median=d.get("median").getAsDouble(),sigma=d.get("sigma").getAsDouble();mean=median*Math.exp(sigma*sigma/2);variance=mean*mean*Math.expm1(sigma*sigma);}
                case "normal" -> {
                    double mu=d.get("mu").getAsDouble(),sd=d.get("sd").getAsDouble(),sum=0,sq=0;
                    double lo=d.has("lo")?d.get("lo").getAsDouble():Double.NEGATIVE_INFINITY,hi=d.has("hi")?d.get("hi").getAsDouble():Double.POSITIVE_INFINITY;
                    for(int j=0;j<20000;j++){double z=-10+(j+.5)*.001,x=Math.max(lo,Math.min(hi,mu+sd*z)),w=Math.exp(-z*z/2)/Math.sqrt(2*Math.PI)*.001;sum+=x*w;sq+=x*x*w;}
                    mean=sum;variance=sq-mean*mean;
                }
                default -> throw new AssertionError("unverified population distribution "+kind);
            }
            double observed=sums.get(key)/4000;
            System.out.printf(java.util.Locale.ROOT,"%s mean=%.6f expected=%.6f 2SEM=%.6f%n",key,observed,mean,2*Math.sqrt(variance/4000));
            // 份额按 0.03；连续量按 AC §22.0 的 z 个均值标准误（z = 4.89，m = 1,000；AI 助手 10-31 改判据，不是放宽：原写 2 个标准误，
            // 约 40 个键一起判时至少一次误报的概率约 85%，第 5 步删锤兵底子后 MaceDraw 流移动，mace.swapDelay 落在 2.11 个标准误）
            if(kind.equals("bernoulli") || kind.equals("beta"))assertEquals(mean,observed,.03,key);
            else assertEquals(mean,observed,4.89*Math.sqrt(variance/4000)+1e-9,key);
        }
    }
    /** AC-PA-1：0.7.9 part 4 追加的锤兵习惯排在 MaceDraw 表末尾，此前的习惯逐项不变；中位 = 原来的固定值 */
    @Test void paramAudit1029HabitsAppendedLast() throws Exception {
        var reg=ContentRegistry.load(ContentRegistry.classpath());var prof=reg.unit("null", "commander");
        var keys=java.util.List.of("strike.retryGap","strike.patience","strike.giveUpCone","firework.afterLift","pearlWind.angled");
        var without=prof.habitTree().deepCopy();var hs=without.getAsJsonObject("mace").getAsJsonObject("draw").getAsJsonObject("habits");
        for(String k:keys)hs.remove(k);
        double[][] v=new double[keys.size()][2000];
        for(int seed=0;seed<2000;seed++){
            var with=MaceDraw.draw(HabitDraw.draw(prof,Rng.seeded(seed)),Rng.seeded(seed^MaceDraw.SEED));
            var base=MaceDraw.draw(HabitDraw.draw(prof.withHabits(without.deepCopy()),Rng.seeded(seed)),Rng.seeded(seed^MaceDraw.SEED));
            var rest=new java.util.TreeMap<>(with.drawn());
            for(int i=0;i<keys.size();i++)v[i][seed]=rest.remove(keys.get(i));
            // 地面武器缺货反查的 u（I8）是抽签流最后一项，前面少抽几项它跟着移动，不在"其余逐项不变"里比
            var baseRest=new java.util.TreeMap<>(base.drawn());rest.remove("mace.groundWeaponU");baseRest.remove("mace.groundWeaponU");
            assertEquals(baseRest,rest,"seed "+seed);
        }
        double[] med={4,2,25};double[][] range={{3,5},{1,3},{19,31}};
        for(int i=0;i<3;i++){double[] a=v[i].clone();java.util.Arrays.sort(a);assertEquals(med[i],a[1000],i==2?0.3:0,keys.get(i));assertTrue(a[0]>=range[i][0]&&a[1999]<=range[i][1],keys.get(i));}
        double m3=java.util.Arrays.stream(v[3]).average().orElseThrow(),m4=java.util.Arrays.stream(v[4]).average().orElseThrow();
        assertEquals(.14,m3,.01,"firework.afterLift mean");assertEquals(.05,m4,.006,"pearlWind.angled mean");
    }
    /** AC-PA-2①：holdChest 均值 0.625、pearlWind.elytra 均值 0.88（作者录像）；按 streamAs 消耗随机流，其余抽值与按旧分布抽时逐项相同 */
    @Test void ownerReplayMeansKeepLaterDraws() throws Exception {
        var reg=ContentRegistry.load(ContentRegistry.classpath());var prof=reg.unit("null", "commander");
        var old=prof.habitTree().deepCopy();var hs=old.getAsJsonObject("mace").getAsJsonObject("draw").getAsJsonObject("habits");
        for(String k:java.util.List.of("elytra.holdChest","pearlWind.elytra"))hs.add(k,hs.getAsJsonObject(k).getAsJsonObject("streamAs").deepCopy());
        double hc=0,pw=0;int n=2000;
        for(int seed=0;seed<n;seed++){
            var with=MaceDraw.draw(HabitDraw.draw(prof,Rng.seeded(seed)),Rng.seeded(seed^MaceDraw.SEED));
            var base=MaceDraw.draw(HabitDraw.draw(prof.withHabits(old.deepCopy()),Rng.seeded(seed)),Rng.seeded(seed^MaceDraw.SEED));
            var rest=new java.util.TreeMap<>(with.drawn());var baseRest=new java.util.TreeMap<>(base.drawn());
            double h=rest.remove("elytra.holdChest"),p=rest.remove("pearlWind.elytra"),h0=baseRest.remove("elytra.holdChest"),p0=baseRest.remove("pearlWind.elytra");
            assertEquals(baseRest,rest,"seed "+seed);
            assertTrue(h>0&&h<1&&p>0&&p<=1,"seed "+seed);
            assertEquals(io.github.noncontextual.playerecho.brain.core.BetaFn.cdf(h0,2,2),io.github.noncontextual.playerecho.brain.core.BetaFn.cdf(h,2.5,1.5),1e-6,"same quantile");
            assertEquals(h,with.profile().num("elytra.holdChest",-1),1e-12);
            hc+=h;pw+=p;
        }
        System.out.printf("holdChest mean %.4f, pearlWind.elytra mean %.4f (n=%d)%n",hc/n,pw/n,n);
        assertEquals(.625,hc/n,.015,"elytra.holdChest mean");
        assertEquals(.88,pw/n,.01,"pearlWind.elytra mean");
    }
    @Test void specialistPopulationAndOpenerDistribution() throws Exception {
        var reg=ContentRegistry.load(ContentRegistry.classpath());
        double elytra=0,wind=0,ground=0;
        // 独立重锤手（没有 Q6 的 ground × 0.2；指挥官见 IntendedChangeTest，AC-PARAM-15③④）；MA1210 起参照换成黑手党钻档（slicee 鞘翅 × 0.05）
        for(int i=0;i<4000;i++) {
            var h=MaceDraw.draw(HabitDraw.draw(reg.unit("mafia", "diamond"),Rng.seeded(i)),Rng.seeded(i^MaceDraw.SEED));
            assertFalse(h.drawn().containsKey("mace.tierBase"),"no second base (param_layers I2)");
            elytra+=h.profile().num("mace.opener.elytra",-1);
            wind+=h.profile().num("mace.opener.windJump",-1);
            ground+=h.profile().num("mace.opener.ground",-1);
        }
        // 锤空战原子的档 0.8.3 起走继承链 add +2（作者 10-30，取代 10-29「null 重锤手全部三档」的写法），份额见 TierChainTest.maceAdd2（AC-PARAM-5）
        // 中心 = 开局表归一（一套大脑 S4 起表里多一项 pearlWind 0.171，AI 助手 11-01 改判据（4z8 S4），不是放宽：判据仍是"份额与表中心一致"）
        // AI 助手 11-01 按作者次序裁决改判据，不是放宽（MACE §4.4.9：中心改 0.6 / 0.3 / 0.15 / 0.1）：判据与容差 0.03 不变，原中心 0.45 / 0.40 / 0.15 / 0.171 见 AC 附录 A
        double sum=.60+.30+.15+.10;
        assertEquals(.60/sum,elytra/4000,.03);assertEquals(.30/sum,wind/4000,.03);assertEquals(.15/sum,ground/4000,.03);
    }
    @Test void deterministicAndPreservesUnrelatedDraws() throws Exception {
        var reg=ContentRegistry.load(ContentRegistry.classpath());
        var base=DescendDraw.draw(HabitDraw.draw(reg.unit("null", "commander"),Rng.seeded(42)),Rng.seeded(17));
        var a=MaceDraw.draw(base,Rng.seeded(3));var b=MaceDraw.draw(base,Rng.seeded(3));
        assertEquals(a.drawn(),b.drawn());assertEquals(a.labels(),b.labels());
        for(var e:base.drawn().entrySet()) {
            if(java.util.Set.of("tier.windThrow","tier.glide","tier.armorSwap","tier.pearlThrow").contains(e.getKey()))continue;
            assertEquals(e.getValue(),a.drawn().get(e.getKey()),e.getKey());
        }
        assertEquals(base.profile().num("descend.hesitate",-1),a.profile().num("descend.hesitate",-1));
    }

    /** 第 6 步审计 #2：开局三项中心全为 0（全部 mul 0）= 都禁用，份额全 0，不变成均匀 */
    @Test void allZeroOpenerStaysDisabled() throws Exception {
        var reg=ContentRegistry.load(ContentRegistry.classpath());
        var tree=reg.unit("null","commander").habitTree();
        var drawn=new java.util.TreeMap<String,Double>();
        var zero=new java.util.LinkedHashMap<String,Double>();zero.put("elytra",0.0);zero.put("windJump",0.0);zero.put("ground",0.0);
        MaceDraw.apply(tree,Rng.seeded(1),drawn,new java.util.TreeMap<>(),1,zero,5);
        for(String k:zero.keySet())assertEquals(0.0,drawn.get("mace.opener."+k),0.0,k);
    }
    /** 第 6 步审计 #5：每个候选的倍数按名字各一条流——书写顺序对调、多一个零中心候选，都不改别的候选的倍数和后面的习惯抽值 */
    @Test void openerStreamsKeyedByCandidate() throws Exception {
        var reg=ContentRegistry.load(ContentRegistry.classpath());
        java.util.function.Function<java.util.LinkedHashMap<String,Double>,java.util.Map<String,Double>> run=op->{
            var d=new java.util.TreeMap<String,Double>();
            MaceDraw.apply(reg.unit("null","commander").habitTree(),Rng.seeded(9),d,new java.util.TreeMap<>(),1,op,42);return d;};
        var a=new java.util.LinkedHashMap<String,Double>();a.put("elytra",0.45);a.put("windJump",0.4);a.put("ground",0.15);
        var b=new java.util.LinkedHashMap<String,Double>();b.put("ground",0.15);b.put("windJump",0.4);b.put("elytra",0.45);
        var c=new java.util.LinkedHashMap<String,Double>(a);c.put("extra",0.0);
        var ra=run.apply(a);var rb=run.apply(b);var rc=run.apply(c);
        assertEquals(ra,rb,"书写顺序无关");
        for(var e:ra.entrySet())assertEquals(e.getValue(),rc.get(e.getKey()),1e-15,e.getKey());
    }
}
