package com.shinpstudio.tsumego;
import android.app.Activity;
import android.content.Intent;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.graphics.Color;
import android.widget.*;
public final class MainActivity extends Activity {
    private static final int CAPTURE=1001;
    private static final int[] budgets={300,1000,2500};
    private AppSettings settings;
    private Spinner size,count,budget,goal,threads,backend,model,region,early;
    private SeekBar opacity,font;
    @Override public void onCreate(Bundle b){
        super.onCreate(b);settings=new AppSettings(this);
        ScrollView scroll=new ScrollView(this);LinearLayout root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);root.setPadding(dp(20),dp(24),dp(20),dp(24));
        root.setBackgroundColor(0xfff6f1e8);scroll.addView(root);setContentView(scroll);
        root.setOnApplyWindowInsetsListener((v,insets)->{
            android.graphics.Insets i=insets.getInsets(android.view.WindowInsets.Type.systemBars());
            v.setPadding(dp(20)+i.left,dp(24)+i.top,dp(20)+i.right,dp(24)+i.bottom);return insets;
        });
        TextView title=new TextView(this);title.setText("詰碁 Overlay");title.setTextSize(28);title.setTextColor(0xff253a36);title.setTypeface(null,1);root.addView(title);
        label(root,"独立した詰碁・死活問題の練習用。盤面から問題領域を推定し、2眼を持つ外壁を生成します。");
        label(root,"KataGo＋詰碁フレーム。完全オフライン。コウや特殊な死活は誤判定することがあります。");
        size=spinner(root,"盤面サイズ",new String[]{"9路","13路"},settings.boardSize()==9?0:1);
        count=spinner(root,"候補手数",new String[]{"1手","2手","3手"},Math.max(0,Math.min(2,settings.candidates()-1)));
        int at=1;for(int i=0;i<budgets.length;i++)if(budgets[i]==settings.budgetMs())at=i;
        budget=spinner(root,"探索時間の目安",new String[]{"軽量 0.3秒","標準 1秒","深読み 2.5秒"},at);
        goal=spinner(root,"問題の種類",new String[]{"自動（外壁色を推定）","相手を殺す","自分が活きる"},settings.goal());
        threads=spinner(root,"探索スレッド",new String[]{"2","4","6"},settings.threads()/2-1);
        backend=spinner(root,"推論方式",new String[]{"GPU優先（未同梱ならCPU）","CPU"},settings.gpu()?0:1);
        model=spinner(root,"AIモデル",new String[]{"標準 b6c96","Lionffen b24c64（試験）"},settings.model());
        region=spinner(root,"探索範囲",new String[]{"標準（2線）","狭い（1線・試験）"},settings.compact()?1:0);
        early=spinner(root,"早期終了",new String[]{"有効（候補が安定した場合）","無効"},settings.early()?0:1);
        label(root,"表示の不透明度");opacity=new SeekBar(this);opacity.setMax(80);opacity.setProgress(settings.opacity()-20);root.addView(opacity);
        label(root,"文字サイズ");font=new SeekBar(this);font.setMax(8);font.setProgress((settings.fontScalePercent()-70)/10);root.addView(font);
        button(root,"盤面位置をリセット",()->{save();settings.resetGrid();Toast.makeText(this,"リセットしました",Toast.LENGTH_SHORT).show();});
        button(root,"詰碁解析を開始",()->{
            save();
            if(!Settings.canDrawOverlays(this)){startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:"+getPackageName())));return;}
            stopService(new Intent(this,ReviewOverlayService.class));
            MediaProjectionManager mgr=getSystemService(MediaProjectionManager.class);
            startActivityForResult(mgr.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()),CAPTURE);
        });
        label(root,"枠調整で外周交点を合わせた後、黒番解析または白番解析を押します。通常のオンライン対局では使わないでください。");
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==CAPTURE&&result==RESULT_OK&&data!=null){
            Intent i=new Intent(this,ReviewOverlayService.class).putExtra(ReviewOverlayService.EXTRA_CAPTURE,data);
            startForegroundService(i);moveTaskToBack(true);
        }
    }
    private void save(){settings.tuning(model.getSelectedItemPosition(),region.getSelectedItemPosition()==1,early.getSelectedItemPosition()==0);settings.engine(goal.getSelectedItemPosition(),2+threads.getSelectedItemPosition()*2,backend.getSelectedItemPosition()==0);settings.save(size.getSelectedItemPosition()==0?9:13,count.getSelectedItemPosition()+1,budgets[budget.getSelectedItemPosition()],opacity.getProgress()+20,70+font.getProgress()*10);}
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private void label(LinearLayout root,String s){TextView v=new TextView(this);v.setText(s);v.setTextSize(15);v.setPadding(0,dp(10),0,dp(6));v.setTextColor(Color.DKGRAY);root.addView(v);}
    private Spinner spinner(LinearLayout root,String label,String[] items,int selected){label(root,label);Spinner s=new Spinner(this);s.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,items));s.setSelection(selected);root.addView(s,new LinearLayout.LayoutParams(-1,dp(48)));return s;}
    private void button(LinearLayout root,String label,Runnable run){Button b=new Button(this);b.setAllCaps(false);b.setText(label);b.setOnClickListener(v->run.run());root.addView(b,new LinearLayout.LayoutParams(-1,dp(54)));}
}
