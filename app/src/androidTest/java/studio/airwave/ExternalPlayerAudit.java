package studio.airwave;
import android.app.*;import android.os.*;import android.content.*;import android.net.Uri;import android.provider.MediaStore;import org.json.*;import java.io.*;

/** Watches only our own EQ service while the user plays an identified player. */
public class ExternalPlayerAudit extends Instrumentation {
 String player;boolean local; @Override public void onCreate(Bundle b){super.onCreate(b);player=b.getString("player","");local=b.getBoolean("local",false)||"true".equals(b.getString("local"));start();}
 @Override public void onStart(){Context c=getTargetContext();JSONObject result=new JSONObject();JSONArray samples=new JSONArray();Uri media=null;File tone=new File(c.getCacheDir(),"external-audit.wav");
 try{
  String allowed="|org.videolan.vlc|echo.music.iad1tya|com.stremio.one|com.google.android.youtube|in.startv.hotstar|";if(!allowed.contains("|"+player+"|"))throw new IllegalArgumentException("Unknown test player");
  startActivitySync(new Intent(c,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));runOnMainSync(()->c.startForegroundService(new Intent(c,AudioService.class)));for(int i=0;i<30&&AudioService.live==null;i++)Thread.sleep(100);
  if(local){new DeviceAudit().tone(tone);ContentValues values=new ContentValues();values.put(MediaStore.Audio.Media.DISPLAY_NAME,"Airwave-QA-test.wav");values.put(MediaStore.Audio.Media.MIME_TYPE,"audio/wav");values.put(MediaStore.Audio.Media.RELATIVE_PATH,"Music/Airwave-QA");values.put(MediaStore.Audio.Media.IS_PENDING,1);media=c.getContentResolver().insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,values);if(media==null)throw new IOException("Unable to create shared test audio");try(InputStream input=new FileInputStream(tone);OutputStream output=c.getContentResolver().openOutputStream(media)){input.transferTo(output);}values.clear();values.put(MediaStore.Audio.Media.IS_PENDING,0);c.getContentResolver().update(media,values,null,null);}
  if(media!=null)c.grantUriPermission(player,media,Intent.FLAG_GRANT_READ_URI_PERMISSION);
  String launch=media==null?"am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p "+player:"am start -a android.intent.action.VIEW -t audio/wav -d "+media+" -p "+player+" -f 268435456";
  if("org.videolan.vlc".equals(player))launch+=" -n org.videolan.vlc/.StartActivity";
  try(android.os.ParcelFileDescriptor pipe=getUiAutomation().executeShellCommand(launch);InputStream input=new android.os.ParcelFileDescriptor.AutoCloseInputStream(pipe);ByteArrayOutputStream output=new ByteArrayOutputStream()){input.transferTo(output);result.put("launchOutput",output.toString("UTF-8"));}
  result.put("localClipOpened",local);boolean attached=false,active=false;
  Bundle status=new Bundle();status.putString("stream","Watching "+player+" for 55 seconds.\n");sendStatus(0,status);
  for(int i=0;i<55;i++){AudioService s=AudioService.live;if(s==null)throw new IOException("EQ service stopped during external playback");JSONObject state=new JSONObject(s.state());attached|=state.optInt("sessions")>0;active|=state.optBoolean("active");if(i%5==0)samples.put(new JSONObject().put("second",i).put("sessions",state.optInt("sessions")).put("active",state.optBoolean("active")));Thread.sleep(1000);}
  result.put("player",player).put("sessionObserved",attached).put("processingObserved",active).put("samples",samples);
 }catch(Throwable e){try{result.put("error",e.toString());}catch(Exception ignored){}}finally{runOnMainSync(()->c.stopService(new Intent(c,AudioService.class)));if(media!=null)c.getContentResolver().delete(media,null,null);tone.delete();try(FileOutputStream out=new FileOutputStream(new File(c.getCacheDir(),"external-"+player+".json"))){out.write(result.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));}catch(Exception ignored){}}
 Bundle done=new Bundle();done.putString("stream",result.toString()+"\n");finish(Activity.RESULT_OK,done);
 }
}
