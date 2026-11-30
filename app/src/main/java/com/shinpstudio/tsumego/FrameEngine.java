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
    private int seq;
    private static final String MODEL_SHA="f57fddf4672364d385d6ab177364ab819810d1123e229cb2649c4f337a2160b1";
    FrameEngine(Context c,AppSettings s){context=c.getApplicationContext();settings=s;}
    void analyze(int[] b,int n,int turn,int ms,int count,Callback cb){
        if(closed||busy){cb.done(null,closed?"エンジン終了済み":"前の解析が終了してから押してください");return;}
        busy=true;
        int mode=settings.goal(),threads=settings.threads();
        worker.execute(()->{
            Result result=null;String error=null;
            try{
                TsumegoFrame f=TsumegoFrame.build(b,n,turn,mode);
                start(threads);
                String id="frame-"+(++seq);
                JSONObject query=new JSONObject().put("id",id).put("boardXSize",n).put("boardYSize",n)
                    .put("rules","chinese").put("komi",f.komi).put("initialPlayer",turn==1?"B":"W")
                    .put("moves",new JSONArray()).put("analyzeTurns",new JSONArray().put(0))
                    .put("maxVisits",50000).put("overrideSettings",new JSONObject().put("maxTime",ms/1000.0));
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
                long start=android.os.SystemClock.elapsedRealtime();
                writer.write(query.toString());writer.newLine();writer.flush();
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(180);
                JSONObject response=null;
                while(response==null){
                    long remaining=deadline-System.nanoTime();
                    if(remaining<=0)throw new IllegalStateException("KataGo解析が時間切れです");
                    String line=lines.poll(remaining,TimeUnit.NANOSECONDS);
                    if(line==null||line.equals("!EXIT!"))throw new IllegalStateException("KataGoが終了しました。logcatを確認してください");
                    JSONObject o;
                    try{o=new JSONObject(line);}catch(JSONException ignored){continue;}
                    if(!id.equals(o.optString("id")))continue;
                    if(o.has("error"))throw new IllegalStateException(o.optString("error"));
                    if(o.has("moveInfos")&&!o.optBoolean("isDuringSearch"))response=o;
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
                result=new Result(moves,visits,android.os.SystemClock.elapsedRealtime()-start,desc);
            }catch(Exception e){stop();error=e.getMessage()==null?e.toString():e.getMessage();Log.e("TsumegoKataGo","analysis failed",e);}
            Result done=result;String err=error;busy=false;
            ui.post(()->{if(!closed)cb.done(done,err);});
        });
    }
    private void start(int threads)throws Exception{
        if(closed)throw new InterruptedException();
        if(process!=null&&process.isAlive())return;
        stop();
        File root=new File(context.getNoBackupFilesDir(),"katago");
        if(!root.isDirectory()&&!root.mkdirs())throw new IOException("KataGoフォルダを作成できません");
        File model=new File(root,"model.bin.gz");
        if(!model.isFile()||!MODEL_SHA.equals(hash(model))){
            File temp=new File(root,"model.partial");
            try(InputStream in=context.getAssets().open("katago/model.bin.gz.asset")){
                Files.copy(in,temp.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            if(!MODEL_SHA.equals(hash(temp))){temp.delete();throw new IOException("モデルのSHA-256不一致");}
            Files.move(temp.toPath(),model.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        File libs=new File(context.getApplicationInfo().nativeLibraryDir);
        File gpu=new File(libs,"libkatago_opencl.so");
        boolean useGpu=settings.gpu()&&gpu.isFile()&&gpu.canExecute();
        File exe=useGpu?gpu:new File(libs,"libkatago.so");
        if(!exe.isFile())throw new IOException("KataGo本体がAPKにありません");
        File cfg=new File(root,"analysis.cfg");
        String config="logToStderr = true\nnumAnalysisThreads = 1\nnumSearchThreadsPerAnalysisThread = "+threads+
            "\nreportAnalysisWinratesAs = SIDETOMOVE\nnnMaxBatchSize = "+(useGpu?Math.max(2,threads/2):1)+
            "\nnnCacheSizePowerOfTwo = 13\nmaxVisits = 50000\nmaxTime = 3\nwinLossUtilityFactor = 0.5\nstaticScoreUtilityFactor = 0.3\ndynamicScoreUtilityFactor = 0.5\n";
        if(useGpu)config+="openclUseFP16 = auto\n";
        Files.write(cfg.toPath(),config.getBytes(StandardCharsets.UTF_8));
        ProcessBuilder builder=new ProcessBuilder(exe.getAbsolutePath(),"analysis","-config",cfg.getAbsolutePath(),"-model",model.getAbsolutePath());
        builder.directory(root);
        if(useGpu){
            File home=new File(root,"opencl");home.mkdirs();builder.environment().put("HOME",home.getAbsolutePath());
            builder.environment().put("LD_LIBRARY_PATH","/vendor/lib64:/vendor/lib64/egl:/odm/lib64");
        }
        Process running=builder.start();process=running;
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
    private static String hash(File file)throws Exception{
        MessageDigest d=MessageDigest.getInstance("SHA-256");
        try(InputStream in=new FileInputStream(file)){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1)d.update(b,0,n);}
        StringBuilder h=new StringBuilder();for(byte x:d.digest())h.append(String.format(Locale.ROOT,"%02x",x&255));return h.toString();
    }
    private void stop(){Process p=process;process=null;if(p!=null)p.destroyForcibly();}
    void close(){closed=true;worker.shutdownNow();stop();}
}
