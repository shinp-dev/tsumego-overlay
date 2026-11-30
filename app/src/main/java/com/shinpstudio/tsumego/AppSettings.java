package com.shinpstudio.tsumego;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Rect;
final class AppSettings {
    private final SharedPreferences p;
    AppSettings(Context c){p=c.getSharedPreferences("settings",Context.MODE_PRIVATE);}
    int model(){return p.getInt("network",0)==1?1:0;}
    boolean compact(){return p.getBoolean("compact_frame",false);}
    boolean early(){return p.getBoolean("early_stop",true);}
    void tuning(int model,boolean compact,boolean early){p.edit().putInt("network",model).putBoolean("compact_frame",compact).putBoolean("early_stop",early).apply();}
    int goal(){return Math.max(0,Math.min(2,p.getInt("frame_goal",0)));}
    int threads(){return p.getInt("search_threads",4)==6?6:p.getInt("search_threads",4)==2?2:4;}
    boolean gpu(){return p.getBoolean("prefer_gpu",true);}
    void engine(int goal,int threads,boolean gpu){p.edit().putInt("frame_goal",goal).putInt("search_threads",threads).putBoolean("prefer_gpu",gpu).apply();}
    int boardSize(){return p.getInt("board_size",13)==9?9:13;}
    void setBoardSize(int n){p.edit().putInt("board_size",n==9?9:13).apply();}
    int candidates(){return p.getInt("candidates",3);}
    int budgetMs(){return p.getInt("budget_ms",1000);}
    int opacity(){return p.getInt("opacity",85);}
    int fontScalePercent(){return p.getInt("font_scale_percent",100);}
    boolean show(){return p.getBoolean("show",true);}
    void show(boolean b){p.edit().putBoolean("show",b).apply();}
    void save(int size,int count,int ms,int opacity,int font){
        p.edit().putInt("board_size",size).putInt("candidates",count).putInt("budget_ms",ms)
            .putInt("opacity",opacity).putInt("font_scale_percent",font).apply();
    }
    Rect grid(int w,int h){
        String suffix=boardSize()==13?"13":"";
        if(!p.contains("gl"+suffix)){
            int d=Math.round(w*.875f),l=(w-d)/2,t=Math.round(h*.237f);
            return new Rect(l,t,l+d,t+d);
        }
        return new Rect(Math.round(p.getFloat("gl"+suffix,0)*w),Math.round(p.getFloat("gt"+suffix,0)*h),
            Math.round(p.getFloat("gr"+suffix,1)*w),Math.round(p.getFloat("gb"+suffix,1)*h));
    }
    void saveGrid(Rect r,int w,int h){
        String suffix=boardSize()==13?"13":"";
        p.edit().putFloat("gl"+suffix,(float)r.left/w).putFloat("gt"+suffix,(float)r.top/h)
          .putFloat("gr"+suffix,(float)r.right/w).putFloat("gb"+suffix,(float)r.bottom/h).apply();
    }
    void resetGrid(){String suffix=boardSize()==13?"13":"";p.edit().remove("gl"+suffix).remove("gt"+suffix).remove("gr"+suffix).remove("gb"+suffix).apply();}
}
