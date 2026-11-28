package studio.airwave;
import android.app.*;import android.os.*;import android.media.audiofx.Equalizer;import org.json.*;import java.io.*;
/** Temporary legacy-engine capability/listening probe; restores the engine. */
public class GlobalEqProbe extends Instrumentation {
 protected boolean probeOnly;
 @Override public void onCreate(Bundle b){super.onCreate(b);probeOnly="true".equals(b.getString("probeOnly"));start();}
 @Override public void onStart(){JSONObject r=new JSONObject();Equalizer eq=null;short[] original=null;boolean wasEnabled=false;try{
  eq=new Equalizer(0,0);int n=eq.getNumberOfBands();r.put("bands",n).put("control",eq.hasControl());wasEnabled=eq.getEnabled();original=new short[n];for(short i=0;i<n;i++)original[i]=eq.getBandLevel(i);short[] range=eq.getBandLevelRange();
  Bundle phase=new Bundle();phase.putString("stream","System EQ probe: six seconds attenuated, then six seconds bypassed.\n");sendStatus(0,phase);
  for(short i=0;i<n;i++)eq.setBandLevel(i,(short)Math.max(range[0],-1200));eq.setEnabled(true);r.put("enabled",eq.getEnabled());Thread.sleep(6000);eq.setEnabled(false);Thread.sleep(6000);r.put("supported",true);
 }catch(Throwable e){try{r.put("supported",false).put("error",e.toString());}catch(Exception ignored){}}
 finally{if(eq!=null){try{if(original!=null&&eq.hasControl()){for(short i=0;i<original.length;i++)eq.setBandLevel(i,original[i]);eq.setEnabled(wasEnabled);}}catch(Exception ignored){}eq.release();}try(FileOutputStream out=new FileOutputStream(new File(getTargetContext().getCacheDir(),"global-eq-probe.json"))){out.write(r.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));}catch(Exception ignored){}}
 Bundle b=new Bundle();b.putString("stream",r.toString()+"\n");finish(Activity.RESULT_OK,b);
 }
}
