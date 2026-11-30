package com.shinpstudio.tsumego;
import org.junit.Test;
import static org.junit.Assert.*;
public class TsumegoFrameTest {
    @Test public void preservesStonesAndLiberties(){
        int n=13;int[] b=new int[n*n];b[11*n+10]=2;b[10*n+10]=1;b[11*n+9]=1;
        TsumegoFrame f=TsumegoFrame.build(b,n,1,1);
        assertTrue(f.wallPoints>0);assertEquals(1,f.wallColor);
        for(int i=0;i<b.length;i++)if(b[i]!=0){
            assertEquals(b[i],f.stones[i]);assertTrue(f.region[i]);
            for(int k:TsumegoFrame.adj(i,n))if(k>=0&&b[k]==0)assertEquals(0,f.stones[k]);
        }
        assertTrue(TsumegoFrame.hasLiberties(f.stones,n));
        assertEquals(f.wallPoints+.5,f.komi,0);
        TsumegoFrame g=TsumegoFrame.build(b,n,1,2);
        assertEquals(2,g.wallColor);assertEquals(-g.wallPoints+.5,g.komi,0);
    }
    @Test public void coordinatesRoundTrip(){
        for(int n:new int[]{9,13})for(int i=0;i<n*n;i++)assertEquals(i,TsumegoFrame.index(TsumegoFrame.vertex(i,n),n));
    }
    @Test public void noRoomDoesNotChangeBoard(){
        int[] b=new int[81];b[0]=1;b[80]=2;
        TsumegoFrame f=TsumegoFrame.build(b,9,1,1);
        assertEquals(0,f.wallPoints);assertArrayEquals(b,f.stones);
    }
}
