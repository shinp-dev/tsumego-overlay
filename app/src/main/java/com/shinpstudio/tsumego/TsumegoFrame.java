package com.shinpstudio.tsumego;

import java.util.*;

/** Heuristic local problem framing, not a proof of equivalence. */
final class TsumegoFrame {
    final int size,wallColor,wallPoints;
    final int[] stones;
    final boolean[] region;
    final double komi;
    TsumegoFrame(int size,int[] stones,boolean[] region,int wallColor,int wallPoints,double komi){
        this.size=size;this.stones=stones;this.region=region;this.wallColor=wallColor;this.wallPoints=wallPoints;this.komi=komi;
    }
    static int[] adj(int i,int n){
        int x=i%n,y=i/n;
        return new int[]{x>0?i-1:-1,x<n-1?i+1:-1,y>0?i-n:-1,y<n-1?i+n:-1};
    }
    static boolean hasLiberties(int[] b,int n){
        boolean[] seen=new boolean[b.length];
        for(int i=0;i<b.length;i++){
            if(b[i]==0||seen[i])continue;
            boolean liberty=false;ArrayDeque<Integer> q=new ArrayDeque<>();q.add(i);seen[i]=true;
            while(!q.isEmpty()){
                int p=q.remove();
                for(int k:adj(p,n))if(k>=0){
                    if(b[k]==0)liberty=true;
                    else if(b[k]==b[i]&&!seen[k]){seen[k]=true;q.add(k);}
                }
            }
            if(!liberty)return false;
        }
        return true;
    }
    // mode 0 = infer attacking color from outside-facing extrema, 1 = attack, 2 = live
    static TsumegoFrame build(int[] original,int n,int turn,int mode){
        return build(original,n,turn,mode,false);
    }
    static TsumegoFrame build(int[] original,int n,int turn,int mode,boolean compact){
        if((n!=9&&n!=13)||original.length!=n*n||(turn!=1&&turn!=2))
            throw new IllegalArgumentException("盤面が不正です");
        int x0=n,x1=-1,y0=n,y1=-1;
        for(int i=0;i<original.length;i++){
            if(original[i]<0||original[i]>2)throw new IllegalArgumentException("石の認識を確認してください");
            if(original[i]==0)continue;
            x0=Math.min(x0,i%n);x1=Math.max(x1,i%n);y0=Math.min(y0,i/n);y1=Math.max(y1,i/n);
        }
        if(x1<0||!hasLiberties(original,n))throw new IllegalArgumentException("盤面の認識を確認してください");
        // Outside-facing extrema: physical board edges do not provide outside evidence.
        double vote=0;
        for(int i=0;i<original.length;i++)if(original[i]!=0){
            int x=i%n,y=i/n;
            double exposure=0;
            if(x==x0)exposure+=x0;
            if(x==x1)exposure+=n-1-x1;
            if(y==y0)exposure+=y0;
            if(y==y1)exposure+=n-1-y1;
            vote+=(original[i]==1?1:-1)*exposure;
        }
        int color=mode==1?turn:mode==2?3-turn:vote==0?turn:vote>0?1:2;
        int margin=compact?1:2;
        x0=x0<=2?0:Math.max(0,x0-margin);x1=x1>=n-3?n-1:Math.min(n-1,x1+margin);
        y0=y0<=2?0:Math.max(0,y0-margin);y1=y1>=n-3?n-1:Math.min(n-1,y1+margin);
        boolean[] region=new boolean[n*n],seen=new boolean[n*n];
        int[] b=original.clone();
        for(int i=0;i<b.length;i++)region[i]=i%n>=x0&&i%n<=x1&&i/n>=y0&&i/n<=y1;
        int wallPoints=0;
        for(int i=0;i<b.length;i++){
            if(region[i]||seen[i])continue;
            List<Integer> component=new ArrayList<>();
            boolean[] member=new boolean[b.length];
            ArrayDeque<Integer> q=new ArrayDeque<>();q.add(i);seen[i]=true;
            while(!q.isEmpty()){
                int p=q.remove();component.add(p);member[p]=true;
                for(int k:adj(p,n))if(k>=0&&!region[k]&&!seen[k]){seen[k]=true;q.add(k);}
            }
            List<Integer> eyes=new ArrayList<>();
            for(int p:component){
                boolean enclosed=true;
                for(int k:adj(p,n))if(k>=0&&!member[k]){enclosed=false;break;}
                if(enclosed)eyes.add(p);
            }
            int e1=-1,e2=-1;
            outer:for(int a:eyes)for(int z:eyes){
                if(a>=z||Math.abs(a%n-z%n)+Math.abs(a/n-z/n)<3)continue;
                if(connectedWithout(component,member,a,z,n)){e1=a;e2=z;break outer;}
            }
            if(e1<0)continue; // Do not create a fragile one-eyed wall.
            for(int p:component)if(p!=e1&&p!=e2)b[p]=color;
            wallPoints+=component.size(); // Chinese area includes the two eyes.
        }
        if(!hasLiberties(b,n))throw new IllegalStateException("外壁生成に失敗しました");
        // Offset guaranteed exterior area; leave the local life/death swing visible to the engine.
        double komi=(color==1?wallPoints:-wallPoints)+0.5;
        return new TsumegoFrame(n,b,region,color,wallPoints,komi);
    }
    private static boolean connectedWithout(List<Integer> component,boolean[] member,int a,int b,int n){
        int start=-1;
        for(int p:component)if(p!=a&&p!=b){start=p;break;}
        if(start<0)return false;
        boolean[] seen=new boolean[member.length];ArrayDeque<Integer> q=new ArrayDeque<>();
        q.add(start);seen[start]=true;int count=0;
        while(!q.isEmpty()){
            int p=q.remove();count++;
            for(int k:adj(p,n))if(k>=0&&member[k]&&k!=a&&k!=b&&!seen[k]){seen[k]=true;q.add(k);}
        }
        return count==component.size()-2;
    }
    static String vertex(int i,int n){return ""+"ABCDEFGHJKLMNOPQRST".charAt(i%n)+(n-i/n);}
    static int index(String s,int n){
        if(s==null||s.length()<2)return -1;
        int x="ABCDEFGHJKLMNOPQRST".indexOf(Character.toUpperCase(s.charAt(0)));
        try{int y=n-Integer.parseInt(s.substring(1));return x>=0&&x<n&&y>=0&&y<n?y*n+x:-1;}
        catch(NumberFormatException e){return -1;}
    }
}
