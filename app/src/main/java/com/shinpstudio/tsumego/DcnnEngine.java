package com.shinpstudio.tsumego;
import android.content.Context;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceError;
import org.json.*;
import java.util.*;

final class DcnnEngine {
    static final class Candidate { final int index; Candidate(int i){index=i;} }
    static final class Result {
        final List<Candidate> moves; final int evaluations; final long millis;
        Result(List<Candidate> m,int e,long t){moves=m;evaluations=e;millis=t;}
    }
    interface Callback { void done(Result result,String error); }
    private final WebView view;
    private boolean ready,closed,busy;
    private String failure;
    DcnnEngine(Context context){
        view=new WebView(context);
        view.getSettings().setJavaScriptEnabled(true);
        view.getSettings().setBlockNetworkLoads(true);
        view.getSettings().setAllowFileAccess(false);
        view.getSettings().setAllowContentAccess(false);
        view.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){return true;}
            @Override public void onPageFinished(WebView v,String url){
                if(closed)return;
                v.evaluateJavascript("typeof window.evaldcnn === 'function' && typeof window.solveTsumego === 'function'", raw->{
                    ready="true".equals(raw);
                    if(!ready)failure="同梱モデルを読み込めません";
                });
            }
            @Override public void onReceivedError(WebView v,WebResourceRequest r,WebResourceError e){
                if(r.isForMainFrame())failure="モデルページの読み込み失敗";
            }
        });
        view.loadUrl("file:///android_asset/solver.html");
    }
    void analyze(int[] board,int size,int turn,int budget,int count,Callback cb){
        if(closed){cb.done(null,"エンジン終了済み");return;}
        if(failure!=null){cb.done(null,failure);return;}
        if(!ready){cb.done(null,"モデル初期化中です。もう一度押してください");return;}
        if(busy){cb.done(null,"前の解析が終了してから押してください");return;}
        JSONArray arr=new JSONArray();for(int i:board)arr.put(i);
        busy=true;
        String code="JSON.stringify(window.solveTsumego("+arr+","+size+","+turn+","+budget+","+count+"))";
        view.evaluateJavascript(code,raw->{
            busy=false;if(closed)return;
            try{
                Object decoded=new JSONTokener(raw==null?"null":raw).nextValue();
                if(!(decoded instanceof String))throw new IllegalStateException("NNから結果が返りません");
                JSONObject obj=new JSONObject((String)decoded);
                if(obj.has("error")){cb.done(null,obj.getString("error"));return;}
                JSONArray ms=obj.getJSONArray("moves");List<Candidate> moves=new ArrayList<>();
                for(int i=0;i<ms.length();i++){
                    int index=ms.getInt(i);
                    if(index>=0&&index<board.length&&board[index]==0)moves.add(new Candidate(index));
                }
                cb.done(new Result(moves,obj.getInt("evaluations"),obj.getLong("millis")),null);
            }catch(Exception e){cb.done(null,e.getMessage()==null?"NN結果の読み取り失敗":e.getMessage());}
        });
    }
    void close(){closed=true;view.stopLoading();view.destroy();}
}
