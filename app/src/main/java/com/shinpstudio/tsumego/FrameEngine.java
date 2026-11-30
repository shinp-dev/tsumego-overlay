package com.shinpstudio.tsumego;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

/** One persistent, offline KataGo JSON analysis process per overlay. */
final class FrameEngine {
    static final class Candidate {final int index;Candidate(int i){index=i;}}
    static final class Result {
        final List<Candidate> moves;final int evaluations;final long millis;final String frame;
        Result(List<Candidate> m,int v,long t,String f){moves=m;evaluations=v;millis=t;frame=f;}
    }
    interface Callback{void done(Result r,String error);}
    private final Context context;
    private final AppSettings settings;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler ui=new Handler(Looper.getMainLooper());
    private volatile boolean closed,busy;
    private volatile Process process;
    private BufferedWriter writer;
    private BlockingQueue<String> lines;
    private int seq, startedSize, startedThreads, startedModel;
    private boolean startedGpu;
    // Worker-thread only. Reuse identical completed queries within this overlay.
    private final Map<String,Result> cache=new LinkedHashMap<String,Result>(32,.75f,true){
        @Override protected boolean removeEldestEntry(Map.Entry<String,Result> e){return size()>64;}
    };
    private static final String MODEL_SHA="f57fddf4672364d385d6ab177364ab819810d1123e229cb2649c4f337a2160b1";
    FrameEngine(Context c,AppSettings s){context=c.getApplicationContext();settings=s;}
    void warmup(int n){
        if(closed)return;
        worker.execute(()->{
            try{start(n,settings.threads());}
            catch(Exception e){stop();if(!closed)Log.w("TsumegoKataGo","Warmup failed; retry on analysis",e);}
        });
    }
    void analyze(int[] b,int n,int turn,int ms,int count,Callback cb){
        if(closed||busy){cb.done(null,closed?"エンジン終了済み":"前の解析が終了してから押してください");return;}
        busy=true;
        int mode=settings.goal(),threads=settings.threads();
        boolean compact=settings.compact(),early=settings.early();
        worker.execute(()->{
            Result result=null;String error=null;
            try{
                long requestedAt=android.os.SystemClock.elapsedRealtime();
                String key=n+":"+turn+":"+mode+":"+compact+":"+early+":"+ms+":"+count+":"+threads+":"+settings.model()+":"+settings.gpu()+":"+Arrays.toString(b);
                Result cached=cache.get(key);
                if(cached!=null){
                    Result hit=new Result(cached.moves,cached.evaluations,0,cached.frame+" / キャッシュ");
                    ui.post(()->{busy=false;if(!closed)cb.done(hit,null);});
                    return;
                }
                TsumegoFrame f=TsumegoFrame.build(b,n,turn,mode,compact);
                start(n,threads);
                String id="frame-"+(++seq);
                JSONObject query=new JSONObject().put("id",id).put("boardXSize",n).put("boardYSize",n)
                    .put("rules","chinese").put("whiteHandicapBonus","0").put("komi",f.komi).put("initialPlayer",turn==1?"B":"W")
                    .put("moves",new JSONArray()).put("analyzeTurns",new JSONArray().put(0))
                    .put("maxVisits",50000).put("analysisPVLen",1).put("overrideSettings",new JSONObject().put("maxTime",ms/1000.0));
                JSONArray initial=new JSONArray(),allow=new JSONArray();
                for(int i=0;i<f.stones.length;i++){
                    String v=TsumegoFrame.vertex(i,n);
                    if(f.stones[i]!=0)initial.put(new JSONArray().put(f.stones[i]==1?"B":"W").put(v));
                    if(f.region[i])allow.put(v); // Include currently occupied points, which may be captured later.
                }
                allow.put("pass");
                JSONArray both=new JSONArray();
                for(String player:new String[]{"B","W"})both.put(new JSONObject().put("player",player)
                    .put("moves",allow).put("untilDepth",1000000));
                query.put("initialStones",initial).put("allowMoves",both);
                if(early&&ms>=1000)query.put("reportDuringSearchEvery",0.20).put("firstReportDuringSearchAfter",0.35);
                long start=android.os.SystemClock.elapsedRealtime();
                writer.write(query.toString());writer.newLine();writer.flush();
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(180);
                JSONObject response=null,lastUseful=null;
                SearchStability stability=new SearchStability();boolean terminated=false;
                while(response==null){
                    long remaining=deadline-System.nanoTime();
                    if(remaining<=0)throw new IllegalStateException("KataGo解析が時間切れです");
                    String line=lines.poll(remaining,TimeUnit.NANOSECONDS);
                    if(line==null||line.equals("!EXIT!"))throw new IllegalStateException("KataGoが終了しました。logcatを確認してください");
                    JSONObject o;
                    try{o=new JSONObject(line);}catch(JSONException ignored){continue;}
                    if(!id.equals(o.optString("id")))continue;
                    if(o.has("error"))throw new IllegalStateException(o.optString("error"));
                    if(o.has("moveInfos")){
                        if(o.optBoolean("isDuringSearch")){
                            if(o.optJSONArray("moveInfos").length()>0)lastUseful=o;
                            if(early&&!terminated&&ms>=1000&&stability.observe(o)){
                                JSONObject terminate=new JSONObject().put("id","stop-"+id).put("action","terminate").put("terminateId",id);
                                writer.write(terminate.toString());writer.newLine();writer.flush();
                                terminated=true;
                            }
                        }else{
                            response=o.optJSONArray("moveInfos").length()==0&&lastUseful!=null?lastUseful:o;
                        }
                    }
                }
                JSONArray infos=response.getJSONArray("moveInfos");
                ArrayList<JSONObject> sorted=new ArrayList<>();
                for(int i=0;i<infos.length();i++)sorted.add(infos.getJSONObject(i));
                sorted.sort(Comparator.comparingInt(o->o.optInt("order",9999)));
                List<Candidate> moves=new ArrayList<>();
                // If pass is the best response, do not present a false move as the best answer.
                for(JSONObject o:sorted){
                    if(moves.isEmpty()&&"pass".equalsIgnoreCase(o.optString("move")))break;
                    int index=TsumegoFrame.index(o.optString("move"),n);
                    if(index>=0&&f.region[index]&&b[index]==0)moves.add(new Candidate(index));
                    if(moves.size()>=count)break;
                }
                int visits=response.getJSONObject("rootInfo").optInt("visits",0);
                String desc=f.wallPoints==0?"外壁なし":(f.wallColor==1?"黒":"白")+"外壁";
                result=new Result(moves,visits,android.os.SystemClock.elapsedRealtime()-start,desc+(terminated?" / 早期終了":""));
                // Avoid caching tiny or empty searches; repeated deliberate searches
                // can still improve a low-visit answer.
                if(visits>=150&&!moves.isEmpty()&&!terminated&&result.millis>=ms*.85)
                    cache.put(key,result);
                Log.i("TsumegoKataGo","size="+n+" visits="+visits+" searchMs="+result.millis+" totalMs="+(android.os.SystemClock.elapsedRealtime()-requestedAt));
            }catch(Exception e){stop();error=e.getMessage()==null?e.toString():e.getMessage();Log.e("TsumegoKataGo","analysis failed",e);}
            Result done=result;String err=error;busy=false;
            ui.post(()->{if(!closed)cb.done(done,err);});
        });
    }
    private void start(int n,int threads)throws Exception{
        if(closed)throw new InterruptedException();
        if(process!=null&&process.isAlive()&&startedSize==n&&startedThreads==threads&&startedModel==settings.model()&&startedGpu==settings.gpu())return;
        stop();
        File root=new File(context.getNoBackupFilesDir(),"katago");
        if(!root.isDirectory()&&!root.mkdirs())throw new IOException("KataGoフォルダを作成できません");
        boolean lion=settings.model()==1;
        String name=lion?"lionffen.bin.gz":"model.bin.gz";
        String expected=MODEL_SHA;
        if(lion){
            try(InputStream in=context.getAssets().open("katago/lionffen.sha256")){
                ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] buf=new byte[128];int len;
                while((len=in.read(buf))!=-1)out.write(buf,0,len);
                expected=new String(out.toByteArray(),StandardCharsets.US_ASCII).trim();
            }
            if(!expected.matches("[a-f0-9]{64}"))throw new IOException("Lionffen checksum missing");
        }
        File model=new File(root,name);
        if(!model.isFile()||!expected.equals(hash(model))){
            File temp=new File(root,"model.partial");
            try(InputStream in=context.getAssets().open("katago/"+name+".asset")){
                Files.copy(in,temp.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            if(!expected.equals(hash(temp))){temp.delete();throw new IOException("モデルのSHA-256不一致");}
            Files.move(temp.toPath(),model.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        File libs=new File(context.getApplicationInfo().nativeLibraryDir);
        File gpu=new File(libs,"libkatago_opencl.so");
        boolean useGpu=settings.gpu()&&gpu.isFile()&&gpu.canExecute();
        File exe=useGpu?gpu:new File(libs,"libkatago.so");
        if(!exe.isFile())throw new IOException("KataGo本体がAPKにありません");
        File cfg=new File(root,"analysis.cfg");
        String config="logToStderr = true\nnumAnalysisThreads = 1\nnumSearchThreadsPerAnalysisThread = "+threads+
            "\nmaxBoardSizeForNNBuffer = "+n+"\nrequireMaxBoardSize = true\nanalysisPVLen = 1\nreportAnalysisWinratesAs = SIDETOMOVE\nnnMaxBatchSize = "+(useGpu?Math.max(2,threads/2):1)+
            "\nnnCacheSizePowerOfTwo = 13\nmaxVisits = 50000\nmaxTime = 3\nwinLossUtilityFactor = 0.15\nstaticScoreUtilityFactor = 0.2\ndynamicScoreUtilityFactor = 0.8\n";
        if(useGpu)config+="openclUseFP16 = auto\n";
        Files.write(cfg.toPath(),config.getBytes(StandardCharsets.UTF_8));
        ProcessBuilder builder=new ProcessBuilder(exe.getAbsolutePath(),"analysis","-config",cfg.getAbsolutePath(),"-model",model.getAbsolutePath());
        builder.directory(root);
        if(useGpu){
            File home=new File(root,lion?"opencl-lionffen":"opencl");home.mkdirs();builder.environment().put("HOME",home.getAbsolutePath());
            builder.environment().put("LD_LIBRARY_PATH","/vendor/lib64:/vendor/lib64/egl:/odm/lib64");
        }
        Process running=builder.start();process=running;
        startedSize=n;startedThreads=threads;startedModel=settings.model();startedGpu=settings.gpu();
        if(closed){running.destroyForcibly();throw new InterruptedException();}
        writer=new BufferedWriter(new OutputStreamWriter(running.getOutputStream(),StandardCharsets.UTF_8));
        BlockingQueue<String> queue=new LinkedBlockingQueue<>();lines=queue;
        Thread stdout=new Thread(()->{
            try(BufferedReader r=new BufferedReader(new InputStreamReader(running.getInputStream(),StandardCharsets.UTF_8))){
                String l;while((l=r.readLine())!=null)queue.offer(l);
            }catch(IOException ignored){}finally{queue.offer("!EXIT!");}
        },"tsumego-stdout");stdout.setDaemon(true);stdout.start();
        Thread stderr=new Thread(()->{
            try(BufferedReader r=new BufferedReader(new InputStreamReader(running.getErrorStream(),StandardCharsets.UTF_8))){
                String l;while((l=r.readLine())!=null)Log.d("TsumegoKataGo",l);
            }catch(IOException ignored){}
        },"tsumego-stderr");stderr.setDaemon(true);stderr.start();
    }
    static final class SearchStability {
        private String previous=""; private int repeats,lastVisits;
        boolean observe(JSONObject o){
            JSONArray a=o.optJSONArray("moveInfos");JSONObject root=o.optJSONObject("rootInfo");
            if(a==null||a.length()<2||root==null)return false;
            int total=root.optInt("visits",0);
            if(total<150||total-lastVisits<25)return false;
            lastVisits=total;
            JSONObject first=null,second=null;
            for(int i=0;i<a.length();i++){
                JSONObject m=a.optJSONObject(i);if(m==null)continue;
                if(m.optInt("order",-1)==0)first=m;
                if(m.optInt("order",-1)==1)second=m;
            }
            if(first==null||second==null)return false;
            String move=first.optString("move");
            double gap=first.optDouble("scoreLead",Double.NaN)-second.optDouble("scoreLead",Double.NaN);
            boolean strong=!move.isEmpty()&&!move.equalsIgnoreCase("pass")&&first.optInt("visits")>=total*.80
                &&gap>=2.0&&second.optInt("visits")>=5;
            if(!strong){previous="";repeats=0;return false;}
            repeats=move.equals(previous)?repeats+1:1;previous=move;
            return repeats>=3;
        }
    }
    private static String hash(File file)throws Exception{
        MessageDigest d=MessageDigest.getInstance("SHA-256");
        try(InputStream in=new FileInputStream(file)){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1)d.update(b,0,n);}
        StringBuilder h=new StringBuilder();for(byte x:d.digest())h.append(String.format(Locale.ROOT,"%02x",x&255));return h.toString();
    }
    private void stop(){Process p=process;process=null;if(p!=null)p.destroyForcibly();}
    void close(){closed=true;worker.shutdownNow();stop();}
}
