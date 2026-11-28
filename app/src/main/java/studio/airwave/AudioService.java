package studio.airwave;

import android.app.*;
import android.os.*;
import android.content.*;
import android.media.*;
import android.media.audiofx.*;
import org.json.*;
import java.util.*;

public class AudioService extends Service {
 public static volatile AudioService live;
 final Map<Integer,Equalizer> effects=new HashMap<>();
 volatile MediaPlayer player; AudioFocusRequest focus; volatile boolean prepared; volatile String message="Start music in a compatible player, or open an audio file.";
 private Virtualizer localSurround;
 StreamingSurround streamingSurround;
 private String surroundMessage = "Open an audio file to try headphone surround.";
 EqCurve curve=new EqCurve(new double[]{60,230,910,3600,14000},new double[]{0,0,0,0,0}); boolean enabled=true,systemMode; short[] originalGlobalLevels; boolean originalGlobalEnabled; int[] freqs={60,230,910,3600,14000}; int low=-12,high=12;
 final BroadcastReceiver sessions = new BroadcastReceiver() {
  @Override public void onReceive(Context context, Intent intent) {
   int id = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, -1);
   if (id <= 0) return;
   String owner = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME);
   boolean external = owner != null && !owner.isEmpty() && !owner.equals(getPackageName())
       && (player == null || id != player.getAudioSessionId());
   if (AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION.equals(intent.getAction())) {
    attach(id);
    if (external) streamingSurround.open(id, owner);
   } else if (AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION.equals(intent.getAction())) {
    release(id);
    if (external) streamingSurround.close(id, owner);
   }
  }
 };
 final BroadcastReceiver noisy = new BroadcastReceiver() {
  @Override public void onReceive(Context context, Intent intent) {
   if (!AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) return;
   streamingSurround.outputLost();
   if (player != null && prepared) try {
    if (player.isPlaying()) {
     player.pause();
     abandonFocus();
     message = "Paused after audio output changed";
    }
   } catch (IllegalStateException ignored) { }
  }
 };
 @Override public void onCreate(){super.onCreate();
  streamingSurround = new StreamingSurround(getSystemService(AudioManager.class));
  NotificationManager nm=getSystemService(NotificationManager.class);nm.createNotificationChannel(new NotificationChannel("audio","Audio processing",NotificationManager.IMPORTANCE_LOW));
  PendingIntent pi=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE);
  startForeground(1,new Notification.Builder(this,"audio").setContentTitle("Cuvra EQ").setContentText("Audio session listener is running").setSmallIcon(R.drawable.ic_notification).setContentIntent(pi).build());
  IntentFilter f=new IntentFilter();f.addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION);f.addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION);
  registerAudioSessions(f);
  IntentFilter noisyFilter=new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);if(Build.VERSION.SDK_INT>=33)registerReceiver(noisy,noisyFilter,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(noisy,noisyFilter);
  boolean requestedSystem=true;try{JSONObject saved=new JSONObject(getSharedPreferences("MainActivity",0).getString("studio","{}"));JSONArray a=saved.optJSONArray("processingGains"),frequencies=saved.optJSONArray("freqs");if(a==null)a=saved.optJSONArray("gains");if(a!=null)tune(a.toString(),saved.optBoolean("enabled",true),frequencies==null?"[60,230,910,3600,14000]":frequencies.toString());requestedSystem=saved.optBoolean("globalMode",true);}catch(Exception ignored){}setSystemMode(requestedSystem);live=this;
 }
 @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag") // API 31-32 lack exported flags; sessions intentionally arrive from external media apps.
 void registerAudioSessions(IntentFilter f){if(Build.VERSION.SDK_INT>=33)registerReceiver(sessions,f,Context.RECEIVER_EXPORTED);else registerReceiver(sessions,f);}
 @Override public int onStartCommand(Intent i,int flags,int id){if(i!=null && "load".equals(i.getAction())){
  clearLocalSurround();
  surroundMessage = "Headphone surround is off.";
  prepared=false;abandonFocus();if(player!=null){release(player.getAudioSessionId());player.release();}
  player=new MediaPlayer();
  if (Build.VERSION.SDK_INT >= 28) player.addOnRoutingChangedListener(router -> {
   if (router == player && !hasBluetoothRoute()) {
    clearLocalSurround();
    surroundMessage = "Headphone surround is off.";
   }
  }, new Handler(getMainLooper()));
  try{player.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());player.setDataSource(this,i.getData());player.setOnPreparedListener(p->{if(p!=player)return;prepared=true;attach(p.getAudioSessionId());startPlayback();});player.setOnCompletionListener(p->{message="Track finished";abandonFocus();});player.setOnErrorListener((p,w,e)->{if(p==player){prepared=false;clearLocalSurround();release(p.getAudioSessionId());message="Unable to play this file";abandonFocus();}return true;});player.prepareAsync();message="Loading audio…";}catch(Exception e){prepared=false;message="Could not open this audio file";}
 }return START_NOT_STICKY;}
 private boolean hasBluetoothRoute() {
  if (Build.VERSION.SDK_INT < 28) return false;
  AudioDeviceInfo route = player == null ? null : player.getRoutedDevice();
  return route != null && (route.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
      || (Build.VERSION.SDK_INT >= 31 && route.getType() == AudioDeviceInfo.TYPE_BLE_HEADSET));
 }
 synchronized void setLocalSurround(boolean enabled) {
  clearLocalSurround();
  surroundMessage = "Headphone surround is off.";
  if (!enabled) return;
  if (!prepared || player == null) {
   surroundMessage = "Open an audio file to try headphone surround.";
   return;
  }
  try {
   if (!hasBluetoothRoute()) {
    surroundMessage = "Play the file through Bluetooth headphones first.";
    return;
   }
   localSurround = new Virtualizer(0, player.getAudioSessionId());
   int mode = Virtualizer.VIRTUALIZATION_MODE_BINAURAL;
   if (!localSurround.canVirtualize(AudioFormat.CHANNEL_OUT_STEREO, mode)
       || !localSurround.forceVirtualizationMode(mode)) {
    throw new UnsupportedOperationException("Binaural mode unavailable");
   }
   if (localSurround.getStrengthSupported()) localSurround.setStrength((short) 450);
   if (localSurround.setEnabled(true) != AudioEffect.SUCCESS) {
    throw new IllegalStateException("Cannot enable surround");
   }
   surroundMessage = "Headphone surround enabled for this file.";
  } catch (RuntimeException e) {
   clearLocalSurround();
   surroundMessage = "Local surround is unavailable. Try Dolby Atmos in phone settings.";
  }
 }
 private synchronized void clearLocalSurround() {
  if (localSurround == null) return;
  try {
   localSurround.setEnabled(false);
  } catch (RuntimeException ignored) {
   // The audio session may already be gone.
  } finally {
   localSurround.release();
   localSurround = null;
  }
 }
 synchronized String surroundState() {
  JSONObject result = new JSONObject();
  try {
   boolean active = prepared && localSurround != null && localSurround.hasControl()
       && localSurround.getEnabled();
   result.put("ready", prepared && Build.VERSION.SDK_INT >= 28);
   result.put("active", active);
   result.put("message", Build.VERSION.SDK_INT < 28 ? "Local surround requires Android 9 or newer."
       : localSurround != null && !active ? "Headphone surround is inactive on this output." : surroundMessage);
  } catch (RuntimeException | JSONException ignored) {
   return "{\"ready\":false,\"active\":false}";
  }
  return result.toString();
 }
 synchronized void attach(int id){if(systemMode&&id!=0)return;if(effects.containsKey(id))return;if(effects.size()>=16){message="Audio session limit reached";return;}Equalizer eq=null;try{
  eq=new Equalizer(0,id);int n=eq.getNumberOfBands();if(n<1){eq.release();message="No EQ bands available";return;}
  if(id==0){originalGlobalEnabled=eq.getEnabled();originalGlobalLevels=new short[n];for(short b=0;b<n;b++)originalGlobalLevels[b]=eq.getBandLevel(b);}
  if(effects.isEmpty()){freqs=new int[n];for(short b=0;b<n;b++)freqs[b]=eq.getCenterFreq(b)/1000;short[] range=eq.getBandLevelRange();low=range[0]/100;high=range[1]/100;}
  effects.put(id,eq);message="Audio session attached";apply(eq);
 }catch(Exception e){if(eq!=null&&!effects.containsKey(id))eq.release();message="EQ unavailable for this audio session";}}
 synchronized void release(int id){Equalizer e=effects.remove(id);if(e!=null){if(id==0&&originalGlobalLevels!=null)try{if(e.hasControl()){for(short b=0;b<originalGlobalLevels.length;b++)e.setBandLevel(b,originalGlobalLevels[b]);e.setEnabled(originalGlobalEnabled);}}catch(Exception ignored){}e.release();}if(id==0)originalGlobalLevels=null;}
 synchronized void setSystemMode(boolean requested){for(Integer id:new ArrayList<>(effects.keySet()))release(id);systemMode=requested;if(requested){attach(0);if(effects.containsKey(0)){message="System-wide EQ ready";return;}systemMode=false;message="System-wide EQ unavailable; session mode selected";}else message="Session EQ ready; restart external playback to attach";if(player!=null&&prepared)try{attach(player.getAudioSessionId());}catch(IllegalStateException ignored){}}
 synchronized void apply(Equalizer eq){try{short[] r=eq.getBandLevelRange();int count=eq.getNumberOfBands();for(short b=0;b<count;b++)eq.setBandLevel(b,curve.millibelsAt(eq.getCenterFreq(b)/1000.0,r[0],r[1]));eq.setEnabled(enabled); }catch(Exception e){message="Audio engine rejected settings";}}
 public synchronized void tune(String json,boolean on,String frequencies){try{JSONArray a=new JSONArray(json),f=new JSONArray(frequencies);if(a.length()!=f.length()||a.length()<1||a.length()>64)return;double[] next=new double[a.length()],source=new double[a.length()];for(int j=0;j<next.length;j++){next[j]=a.getDouble(j);source[j]=f.getDouble(j);}curve=new EqCurve(source,next);enabled=on;for(Equalizer e:effects.values())apply(e);}catch(Exception ignored){}}
 void abandonFocus(){if(focus!=null)getSystemService(AudioManager.class).abandonAudioFocusRequest(focus);}
 void startPlayback(){
  if(player==null||!prepared)return;
  if(focus==null)focus=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()).setOnAudioFocusChangeListener(change->{if(change<0 && player!=null)try{player.pause();message="Paused for another audio source";}catch(Exception ignored){}},new Handler(getMainLooper())).build();
  try{if(getSystemService(AudioManager.class).requestAudioFocus(focus)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED){player.start();message=effects.containsKey(0)||effects.containsKey(player.getAudioSessionId())?"Local audio • EQ attached":"Local audio • EQ unavailable";}else message="Audio focus unavailable; try again";}catch(IllegalStateException e){prepared=false;message="Playback unavailable; reopen the audio file";}
 }
 public synchronized void toggle(){new Handler(getMainLooper()).post(()->{if(player!=null&&prepared)try{if(player.isPlaying()){player.pause();abandonFocus();message="Local audio paused";}else startPlayback();}catch(Exception ignored){}});}
 public synchronized String state(){JSONObject o=new JSONObject();try{o.put("running",true);o.put("systemMode",systemMode);o.put("sessions",effects.size());o.put("message",message);o.put("freqs",new JSONArray(freqs));o.put("low",low);o.put("high",high);boolean playing=false;if(player!=null&&prepared)try{playing=player.isPlaying();}catch(IllegalStateException ignored){}o.put("playing",playing);boolean control=false;for(Equalizer e:effects.values())try{control|=e.hasControl() && e.getEnabled();}catch(IllegalStateException ignored){}o.put("active",control);String route="No Bluetooth audio output detected";for(AudioDeviceInfo d:getSystemService(AudioManager.class).getDevices(AudioManager.GET_DEVICES_OUTPUTS))if(d.getType()==AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || d.getType()==AudioDeviceInfo.TYPE_BLE_HEADSET)route=d.getProductName().toString();o.put("route",route);}catch(Exception ignored){}return o.toString();}
 @Override public void onDestroy(){unregisterReceiver(sessions);unregisterReceiver(noisy);streamingSurround.setEnabled(false);abandonFocus();synchronized(this){clearLocalSurround();for(Integer id:new ArrayList<>(effects.keySet()))release(id);if(player!=null)player.release();}live=null;super.onDestroy();}
 @Override public IBinder onBind(Intent i){return null;}
}
