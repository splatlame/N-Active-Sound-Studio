package com.grandeur5w.activesound;
import android.content.*;import android.media.*;import android.os.*;import org.json.*;import java.io.*;import java.util.*;import java.util.concurrent.*;
/** Serialized app controller. UI never loads/decode samples or performs OEM IPC. */
public final class PortController {
 static final double DEFAULT_MASTER=.20;
 final Profile installedVehicle=new Profile();final VehiclePlatforms.Platform activePlatform=installedVehicle.matches?installedVehicle.platform:(SimBuild.ENABLED?VehiclePlatforms.IONIQ5_NE_EV:null);final boolean vehicleHardware=activePlatform!=null;volatile boolean compatibilityBusy;final RevInput rev=new RevInput();StudioPresets presets;int presetNumber=1;long noticeId;String noticeText="";volatile VehicleReader vehicleReader;volatile boolean inputRequested;SoundLog runtimeLog;long nextInputAttempt;boolean savePending;long saveAfter;
 private long mixerPackRevision=-1,loadStarted=-1;private volatile long loadRevision;private String requestedPreview="";private int lastRevGuard=-1;
 private String loadingLiveKey,preparedLiveKey;
 private long loadingPackRevision=-1,preparedPackRevision=-1;
 private boolean playAfterLoad,powerAfterPack,wakeRetried,libraryReady,autoStartRequested,userStopped;
 volatile boolean autoStartEnabled=true;
 private static final long WAKE_WINDOW_MS=120000L;
 private long wakeUntil=-1,nextWakeCheck;
 // These own workers must stay responsive beside a busy media UI. Sample
 // preparation already stops old PCM before decoding, so it need not be in
 // Android's heavily throttled background nice/cgroup class.
 private static ThreadFactory workerFactory(final String name){return new ThreadFactory(){public Thread newThread(final Runnable r){return new Thread(new Runnable(){public void run(){try{android.os.Process.setThreadPriority(-4);}catch(RuntimeException denied){}r.run();}},name);}};}
 final java.util.concurrent.ThreadPoolExecutor loadWork=new java.util.concurrent.ThreadPoolExecutor(1,1,0,TimeUnit.MILLISECONDS,new java.util.concurrent.ArrayBlockingQueue<Runnable>(1),workerFactory("studio-sample-loader"),new java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy());
 static synchronized PortController peek(){return instance;}
 private static PortController instance;public static synchronized PortController get(Context c){if(instance==null)instance=new PortController(c.getApplicationContext());return instance;}
 final java.util.concurrent.atomic.AtomicInteger packChecks=new java.util.concurrent.atomic.AtomicInteger();final ExecutorService packWork=Executors.newSingleThreadExecutor(workerFactory("studio-pack-work"));final Context context;final ScheduledExecutorService control=Executors.newSingleThreadScheduledExecutor(workerFactory("studio-control"));LabLibrary library;JSONObject vehicle,config,prefs,carData;String carId="",slot="default",configurationId="",inputMode="vehicle",preview="",status="라이브러리 준비 중";boolean custom,on,loading,muted,ignition=true;double master=DEFAULT_MASTER,rpm=800,pedal,brake;int gear=0;volatile JSONObject snapshot=new JSONObject();long lastPublish,commandRevision;volatile long layoutRevision;volatile byte[] layoutPayload;volatile PortSession session;volatile long cancellationEpoch;final LinkedHashMap<String,Object[]> pendingControls=new LinkedHashMap<String,Object[]>();boolean controlsQueued;volatile LabMixer mixer;volatile EngineStatus engineStatus=EngineStatus.idle();JSONArray vehicles=new JSONArray();final Set<String> configurationIds=new HashSet<String>();
 final ControlPacer controlPacer=new ControlPacer();final DriveTransitions gearChanges=new DriveTransitions(vehicleHardware ? Math.max(activePlatform.actualForwardGears, activePlatform.modeledForwardGears) : 0);long lastMotionLog,lastLoggedGearChange,lastForwardEngagement=-1,lastGearObservationEpoch=-1;final java.util.concurrent.atomic.AtomicBoolean motionLogPending=new java.util.concurrent.atomic.AtomicBoolean();
 private PortController(Context c){
  context=c;SharedPreferences appPrefs=c.getSharedPreferences("studio08",0);Ioniq5VirtualRpmModel.eShiftEnabled=appPrefs.getBoolean("eShiftEnabled",true);EvolutionSynth.enabled=appPrefs.getBoolean("evolutionEnabled",false);autoStartEnabled=appPrefs.getBoolean("autoStartEnabled",true);autoStartRequested=autoStartEnabled&&vehicleHardware;presets=new StudioPresets(c.getSharedPreferences("studio090presets",0));presetNumber=presets.selected();
  control.execute(new Runnable(){public void run(){initializeLibrary();}});
  control.scheduleAtFixedRate(new Runnable(){public void run(){if(controlPacer.due(SystemClock.elapsedRealtimeNanos()))tick();}},100,20,TimeUnit.MILLISECONDS);
 }
 private boolean initializeLibrary(){
  if(libraryReady)return true;
  try{
   StudioDefaults.migrate(context);
   if(library==null)library=new LabLibrary(context);
   vehicles=library.data.getJSONArray("vehicles");
   carId=context.getSharedPreferences("studio08",0).getString("car","");
   if(!library.vehicles.containsKey(carId)){
    carId=vehicles.getJSONObject(0).getString("carId");
    for(int i=0;i<vehicles.length();i++)if(vehicles.getJSONObject(i).getString("carId").contains("E46M3_05")){carId=vehicles.getJSONObject(i).getString("carId");break;}
   }
   loadCar();
   SharedPreferences storage=context.getSharedPreferences("studio081storage",0);
   library.pack.select(storage.getString("location","auto"));
   libraryReady=true;status="꺼짐 · 차량과 사운드를 선택하세요";
   beginStorageCheck(false,null);publish();
   return true;
  }catch(Exception failure){
   prefs=null;carData=null;config=null;
   String reason="라이브러리 확인 대기 · "+failure.getMessage();
   if(!reason.equals(status)){status=reason;android.util.Log.w("ASD_WAKE",reason);publish();}
   return false;
  }
 }
 public JSONObject model(){return snapshot;}
 public void dispatch(final String action,final JSONObject args){
  if(action.equals("revHold")||action.equals("revEnd")||action.equals("revBrakeHold")||action.equals("revBrakeEnd")){control.execute(new Runnable(){public void run(){long token=args.optLong("token"),now=SystemClock.elapsedRealtime();if(action.equals("revHold"))rev.hold(token,now);else if(action.equals("revEnd"))rev.release(token,now);else if(action.equals("revBrakeHold"))rev.holdBrake(token,now);else rev.releaseBrake(token,now);}});return;}

  if(action.equals("stopPreview")||action.equals("power")&&args!=null&&args.has("on")&&!args.optBoolean("on")){cancellationEpoch++;PortSession active=session;if(active!=null)active.close("전원 OFF 또는 미리듣기 종료 요청");}
  boolean volume=action.equals("master")||args!=null&&(action.equals("channel")||action.equals("effect"))&&!args.has("enabled")&&!args.has("profileId")&&!args.has("assetId")&&!args.has("autoStock");
  if(volume){synchronized(pendingControls){String key=action+":"+(args==null?"":args.optString("id")+args.optString("channel"));Object[] old=pendingControls.get(key);JSONObject next=old==null?new JSONObject():(JSONObject)old[1];if(args!=null){Iterator<String> keys=args.keys();while(keys.hasNext()){String k=keys.next();try{next.put(k,args.opt(k));}catch(Exception ignored){}}}pendingControls.put(key,new Object[]{action,next});if(controlsQueued)return;controlsQueued=true;}control.schedule(new Runnable(){public void run(){flushControls();}},16,TimeUnit.MILLISECONDS);return;}
  control.execute(new Runnable(){public void run(){flushControls();perform(action,args==null?new JSONObject():args);}});
 }
 void perform(String action,JSONObject args){try{act(action,args);}catch(Exception e){status="처리 실패 · "+e.getMessage();}commandRevision++;if(lightAction(action))publishControls();else publish();}
 static boolean lightAction(String action){return action.equals("power")||action.equals("revMode")||action.equals("revStart")||action.equals("revBrakeStart")||action.equals("soundView")||action.equals("eShift")||action.equals("evolution")||action.equals("autoStart")||action.equals("stopPreview")||action.equals("masterMute")||action.equals("mute");}
 void flushControls(){ArrayList<Object[]> work;synchronized(pendingControls){work=new ArrayList<Object[]>(pendingControls.values());pendingControls.clear();controlsQueued=false;}for(Object[] command:work){try{act((String)command[0],(JSONObject)command[1]);}catch(Exception e){status="처리 실패 · "+e.getMessage();}commandRevision++;}if(!work.isEmpty())publishControls();}

 void loadCar()throws Exception{
  vehicle=library.vehicles.get(carId);
  if(vehicle==null)throw new IOException("브랜드 범위 밖 차량");
  String path=vehicle.optString("configurationsFile","library/vehicles/"+carId+".json");
  carData=new JSONObject(new String(StudioAssets.bytes(context,path),"UTF-8"));
  carData.put("configurations",ConfigurationOrder.sorted(carData.getJSONArray("configurations")));
  JSONArray configs=carData.getJSONArray("configurations");
  configurationIds.clear();
  for(int i=0;i<configs.length();i++)configurationIds.add(configs.getJSONObject(i).getString("id"));
  StockEquipment.apply(context,carData,library);
  SharedPreferences meta=context.getSharedPreferences("studio08selection",0);
  slot=meta.getString(carId+"|slot","default");
  custom=meta.getBoolean(carId+"|"+slot+"|custom",false);
  configurationId=basicConfiguration();
  String saved=currentConfiguration(meta.getString(carId+"|"+slot+"|configuration",configurationId));
  if(hasChoice(configs,saved))configurationId=saved;
  loadPrefs();
 }
 String currentConfiguration(String id){return library.catalogIds.configuration(id,carId,configurationIds);}
 String basicConfiguration()throws JSONException{
  JSONArray configs=carData.getJSONArray("configurations");
  String preferred=vehicle.optString("defaultConfigurationId");
  return hasChoice(configs,preferred)?preferred:configs.getJSONObject(0).getString("id");
 }
 String key(){return carId+"|"+slot+"|"+configurationId+"|"+custom;}
 void selectConfiguration()throws Exception{
  JSONArray cs=carData.getJSONArray("configurations");config=null;
  for(int i=0;i<cs.length();i++)if(configurationId.equals(cs.getJSONObject(i).getString("id")))config=cs.getJSONObject(i);
  if(config==null)throw new IOException("지원하지 않는 연결 구성");
 }
 void loadFactoryPrefs()throws Exception{selectConfiguration();prefs=StockSelection.factoryProfile(carData.getJSONObject("factories").getJSONObject(configurationId));master=DEFAULT_MASTER;}
 void loadPrefs()throws Exception{
  selectConfiguration();
  SharedPreferences store=context.getSharedPreferences("studio08cars",0);
  String loadedKey=key();
  if(!store.contains(loadedKey))loadedKey=PreferenceSchema.storedKey(store.getAll(),carId,slot,configurationId,custom,library.catalogIds,configurationIds);
  String saved;
  try{saved=loadedKey==null?null:store.getString(loadedKey,null);}catch(ClassCastException invalid){throw new IOException("저장된 프로필 형식 확인 필요",invalid);}
  if(saved==null){
   prefs=StockSelection.factoryProfile(carData.getJSONObject("factories").getJSONObject(configurationId));
  }else prefs=stemDefaults(new JSONObject(saved));
  master=savedVolume(store.getFloat((loadedKey==null?key():loadedKey)+"|masterVolume",Float.NaN),DEFAULT_MASTER);
 }
 private static double savedVolume(double value,double fallback){return value>=0&&value<=1?value:fallback;}
 private JSONObject stemDefaults(JSONObject prefs)throws JSONException,IOException{
  prefs=PreferenceSchema.current(prefs);
  PreferenceSchema.upgradeSources(prefs,library.catalogIds,library.profiles.keySet(),library.files.keySet());
  return prefs.put("engineVolume",savedVolume(prefs.optDouble("engineVolume"),1.0))
          .put("exhaustVolume",savedVolume(prefs.optDouble("exhaustVolume"),1.0));
 }
 void save(){
  savePending=false;if(prefs==null)return;
  context.getSharedPreferences("studio08selection",0).edit().putString(carId+"|slot",slot).putString(carId+"|"+slot+"|configuration",configurationId).putBoolean(carId+"|"+slot+"|custom",custom).apply();
  String profile=key();
  context.getSharedPreferences("studio08cars",0).edit().putString(profile,prefs.toString()).putFloat(profile+"|masterVolume",(float)master).apply();
  context.getSharedPreferences("studio08",0).edit().putString("car",carId).putFloat("master",(float)master).apply();
 }
 void act(String action,JSONObject a)throws Exception{
  if(action.equals("compatibilityExport")){exportCompatibility();return;}
  if(!libraryReady&&!initializeLibrary()){
   if(action.equals("power")&&a.has("on")){
    if(!a.optBoolean("on")){stop("꺼짐");return;}
    if(wakeUntil>=0){powerAfterPack=true;loading=true;status="음원팩 확인 후 재생";return;}
   }
   throw new IOException(status);
  }
  if(action.equals("presetSave")){int number=a.getInt("number");presets.save(number,new JSONObject().put("carId",carId).put("slot",slot).put("configurationId",configurationId).put("custom",custom).put("prefs",prefs).put("master",master).put("muted",muted));presetNumber=number;noticeText=number+"번 프리셋에 저장되었습니다.";noticeId++;return;}
  if(action.equals("presetSelect")){int number=a.getInt("number");JSONObject saved=presets.load(number);if(saved!=null){String car=saved.getString("carId");if(!library.vehicles.containsKey(car))throw new IOException("프리셋 차량을 찾을 수 없습니다");save();stopSelection("프리셋 불러오는 중");carId=car;loadCar();slot=saved.getString("slot");configurationId=currentConfiguration(saved.getString("configurationId"));custom=saved.getBoolean("custom");loadPrefs();prefs=stemDefaults(LabLibrary.copy(saved.getJSONObject("prefs")));master=savedVolume(saved.optDouble("master"),DEFAULT_MASTER);muted=saved.optBoolean("muted");save();}presets.select(number);presetNumber=number;start("");return;}
  if(action.equals("effectReset")){String id=a.getString("id");if(!Arrays.asList(LabMixer.IDS).contains(id))throw new IOException("효과 ID 오류");JSONObject factory=carData.getJSONObject("factories").getJSONObject(configurationId).getJSONObject("effects").getJSONObject(id);prefs.getJSONObject("effects").put(id,StockSelection.factoryEffect(factory));prefs.put("userModified",true);reload();return;}
  if(action.equals("revMode")){
   boolean enabled=a.getBoolean("enabled");
   if(enabled){
    if(rev.active)return;if(!stationaryForRev())throw new IOException("REV 모드는 정차·P/N에서 사용할 수 있습니다");
    JSONObject selected=runtimePrefs();String selectionKey=AudioSelection.key(selected);boolean restore=on&&preview.isEmpty()||liveStartPending(),reuse=canReuseMixer(selectionKey);
    if(loading&&selectionKey.equals(loadingLiveKey)&&loadingPackRevision==library.pack.revision){if(session!=null&&!session.finished){session.close("REV 준비 · 이전 출력 종료");if(!session.await())throw new IOException("이전 출력 정리 중");}session=null;on=false;preview="@rev";requestedPreview="@rev";playAfterLoad=true;rev.enable(SystemClock.elapsedRealtime(),680,restore);rpm=rev.rpm;pedal=brake=0;gear=1;ignition=true;status="REV 전체 음원 준비 중";return;}
    if(restore&&reuse&&session!=null&&!session.finished&&session.active.get()){
     rev.enable(SystemClock.elapsedRealtime(),mixer.idleRpm,true);preview="@rev";session.vehicleInput=false;mixer.resetGearObservation();rpm=rev.rpm;pedal=brake=0;gear=1;ignition=true;status="REV 모드 · 공회전";return;
    }
    LabMixer ready=reuse?mixer:null;stop("REV 모드 준비");rev.enable(SystemClock.elapsedRealtime(),mixer==null?800:mixer.idleRpm,restore);rpm=rev.rpm;pedal=brake=0;gear=1;ignition=true;
    try{if(ready!=null)startPrepared(ready,"@rev",false,0);else startWith(runtimePrefs(),"@rev");}catch(Exception failure){rev.cancel();throw failure;}
   }else if(rev.active){
    boolean restore=rev.restoreLive;
    if(restore&&!loading&&session!=null&&!session.finished&&session.active.get()){
     rev.cancel();preview="";session.reader=vehicleReader;session.vehicleInput=inputMode.equals("vehicle");mixer.resetGearObservation();status="차량 입력 재생으로 복귀";
    }else{stop("REV 모드 꺼짐");if(restore)start("");}
   }return;
  }
  if(action.equals("revStart")||action.equals("revBrakeStart")){if(!rev.active)throw new IOException("REV 모드를 먼저 켜세요");if(!stationaryForRev())throw new IOException("REV는 정차·P/N에서 사용할 수 있습니다");if(loading)throw new IOException("음원 준비가 끝난 뒤 눌러주세요");if(action.equals("revStart"))rev.accelerate(a.getLong("token"),SystemClock.elapsedRealtime());else rev.brake(a.getLong("token"),SystemClock.elapsedRealtime());return;}
  if(action.equals("storageCheck")){if(library.pack.checking)throw new IOException("이미 음원팩 검사 중입니다");stop("음원팩 검사 · 꺼짐");beginStorageCheck(true,null);return;}
  if(action.equals("storageSelect")){stop("저장소 변경 · 꺼짐");library.pack.select(a.getString("id"));context.getSharedPreferences("studio081storage",0).edit().putString("location",library.pack.selectedId).apply();beginStorageCheck(false,null);return;}
  if(action.equals("power")){boolean desired=a.has("on")?a.getBoolean("on"):!(on||liveStartPending());if(desired){userStopped=false;if(!rev.active)start("");}else{userStopped=true;autoStartRequested=false;stop("꺼짐");}return;}
  if(action.equals("car")){String selected=a.getString("id");if(!library.vehicles.containsKey(selected))throw new IOException("브랜드 범위 밖 차량");save();stopSelection("차량 변경");carId=selected;loadCar();save();start("");return;}
  if(action.equals("slot")||action.equals("configuration")||action.equals("custom")){save();if(action.equals("slot")){String s=a.getString("id");if(!Arrays.asList("default","custom1","custom2","custom3").contains(s))throw new IOException("프로필 오류");slot=s;SharedPreferences meta=context.getSharedPreferences("studio08selection",0);configurationId=currentConfiguration(meta.getString(carId+"|"+slot+"|configuration",basicConfiguration()));custom=meta.getBoolean(carId+"|"+slot+"|custom",false);}if(action.equals("configuration"))configurationId=currentConfiguration(a.getString("id"));if(action.equals("custom"))custom=a.getBoolean("enabled");loadPrefs();reload();return;}
  if(action.equals("master")){master=range(a.getDouble("value"),0,1);if(mixer!=null)mixer.master=master;saveSoon();return;}
  if(action.equals("masterMute")||action.equals("mute")){muted=a.has("muted")?a.getBoolean("muted"):!muted;if(mixer!=null)mixer.muted=muted;return;}
  if(action.equals("reset")){SharedPreferences store=context.getSharedPreferences("studio08cars",0);SharedPreferences.Editor edit=store.edit();String prefix=carId+"|"+slot+"|";for(String k:store.getAll().keySet())if(k.startsWith(prefix))edit.remove(k);if(!edit.commit())throw new IOException("초기화 저장 실패");configurationId=basicConfiguration();custom=false;loadFactoryPrefs();reload();return;}
  if(action.equals("channel")){String ch=a.getString("channel");if(!ch.equals("engine")&&!ch.equals("exhaust"))throw new IOException("채널 오류");boolean reload=false;if(a.has("profileId")){String id=a.getString("profileId");if(!hasChoice(channelChoices(ch),id))throw new IOException("현재 차량에서 지원하지 않는 음원");prefs.put(ch+"ProfileId",id);prefs.remove("playback"+(ch.equals("engine")?"Engine":"Exhaust")+"ProfileId");reload=true;}if(a.has("volume"))prefs.put(ch+"Volume",range(a.getDouble("volume"),0,1));if(a.has("enabled")){prefs.put(ch+"Enabled",a.getBoolean("enabled"));reload=true;}prefs.put("userModified",true);if(reload){save();reload();}else{saveSoon();if(mixer!=null)mixer.controls(prefs);}return;}
  if(action.equals("effect")){String id=a.getString("id");int index=Arrays.asList(LabMixer.IDS).indexOf(id);if(index<0)throw new IOException("효과 오류");JSONObject s=prefs.getJSONObject("effects").getJSONObject(id),resolved=a.has("profileId")||a.has("assetId")||a.has("enabled")?resolved(id):null;boolean reload=false;if(a.has("autoStock")){if(a.getBoolean("autoStock")){JSONObject factory=carData.getJSONObject("factories").getJSONObject(configurationId).getJSONObject("effects").getJSONObject(id);StockSelection.restore(s,factory);reload=true;}else StockSelection.manual(s);}for(String field:new String[]{"assetId","profileId"})if(a.has(field)){String selected=a.getString(field);if(selected.equals("@stock")){JSONObject factory=carData.getJSONObject("factories").getJSONObject(configurationId).getJSONObject("effects").getJSONObject(id);StockSelection.restore(s,factory);reload=true;continue;}if(!contains(resolved.optJSONArray(field.equals("assetId")?"assetIds":"profileIds"),selected)&&!(selected.equals(s.optString(field,""))&&knownEffectSource(id,field.equals("assetId")?"asset":"profile",selected)))throw new IOException("현재 차량에서 지원하지 않는 효과 음원");s.put(field,selected);StockSelection.manual(s);reload=true;}for(String field:new String[]{"volume","intensity","frequency","length","sampleLength"})if(a.has(field)){double low=field.equals("frequency")?.2:field.equals("length")?.04:field.equals("sampleLength")?.001:0,high=field.equals("frequency")?12:field.equals("length")?3:field.equals("sampleLength")?180:1;s.put(field,range(a.getDouble(field),low,high));}if(a.has("enabled")){if(a.getBoolean("enabled")&&!resolved.optBoolean("supported")&&!hasKnownEffectSelection(id,s))throw new IOException("확보된 연결 음원이 없습니다");s.put("enabled",a.getBoolean("enabled"));if(a.getBoolean("enabled")){boolean picked=false;if(s.isNull("profileId")&&resolved.optJSONArray("profileIds").length()>0){s.put("profileId",resolved.getJSONArray("profileIds").getString(0));picked=true;}if(s.isNull("assetId")&&resolved.optJSONArray("assetIds").length()>0){s.put("assetId",resolved.getJSONArray("assetIds").getString(0));picked=true;}if(picked)StockSelection.manual(s);}reload=true;}prefs.put("userModified",true);if(reload){save();reload();}else{saveSoon();if(mixer!=null)mixer.controls(prefs);}return;}
  if(action.equals("soundView")){String mode=a.getString("id");if(!mode.equals("interior")&&!mode.equals("exterior"))throw new IOException("청취 시점 오류");prefs.put("soundView",mode);if(mixer!=null)mixer.view.interior=mode.equals("interior");save();return;}
  if(action.equals("eShift")){boolean next=a.has("enabled")?a.getBoolean("enabled"):!Ioniq5VirtualRpmModel.eShiftEnabled;Ioniq5VirtualRpmModel.eShiftEnabled=next;context.getSharedPreferences("studio08",0).edit().putBoolean("eShiftEnabled",next).apply();return;}
  if(action.equals("evolution")){boolean next=a.has("enabled")?a.getBoolean("enabled"):!EvolutionSynth.enabled;EvolutionSynth.enabled=next;context.getSharedPreferences("studio08",0).edit().putBoolean("evolutionEnabled",next).apply();return;}
  if(action.equals("autoStart")){boolean next=a.has("enabled")?a.getBoolean("enabled"):!autoStartEnabled;autoStartEnabled=next;if(!next)autoStartRequested=false;context.getSharedPreferences("studio08",0).edit().putBoolean("autoStartEnabled",next).apply();return;}

  if(action.equals("effectsOff")){for(String id:LabMixer.IDS)prefs.getJSONObject("effects").getJSONObject(id).put("enabled",false);save();if(mixer!=null)mixer.settings(runtimePrefs());return;}
  if(action.equals("preview")){String id=a.getString("id"),kind=a.optString("kind","");if(kind.equals("loop")||kind.equals("shot")){JSONObject selection=runtimePrefs();JSONObject effect=selection.getJSONObject("effects").getJSONObject(id);if(kind.equals("loop")){effect.put("assetId",JSONObject.NULL);effect.put("stockAssetIds",JSONObject.NULL);}else effect.put("profileId",JSONObject.NULL);if(session!=null&&!session.finished){session.close();if(!session.await())throw new IOException("출력 정리 중");}startWith(selection,id);}else start(id);return;}if(action.equals("stopPreview")){stop("미리듣기 종료");return;}
  throw new IOException("알 수 없는 조작: "+action);
 }
 static double range(double value,double low,double high)throws IOException{if(Double.isNaN(value)||Double.isInfinite(value)||value<low||value>high)throw new IOException("조절 범위 오류");return value;}
 static boolean contains(JSONArray list,String id){if(list==null)return false;for(int i=0;i<list.length();i++)if(id.equals(list.optString(i)))return true;return false;}
 static boolean hasChoice(JSONArray choices,String id){for(int i=0;i<choices.length();i++)if(id.equals(choices.optJSONObject(i).optString("id")))return true;return false;}
 private boolean liveStartPending(){return powerAfterPack||loading&&playAfterLoad&&requestedPreview.isEmpty();}
 void reload()throws Exception{
  save();
  if(powerAfterPack||packChecks.get()>0||!library.pack.available())return;
  JSONObject selected=runtimePrefs();String key=AudioSelection.key(selected);
  if(loading&&key.equals(loadingLiveKey)&&loadingPackRevision==library.pack.revision){publishState();return;}
  if(canReuseMixer(key)){mixer.settings(selected);configureMixer(mixer);if(!on&&preview.isEmpty()){preparedLiveKey=key;preparedPackRevision=library.pack.revision;status="음원 준비 완료 · 꺼짐";}publishState();return;}
  boolean playing=on||!preview.isEmpty()||loading&&playAfterLoad;
  queueMixer(selected,loading?requestedPreview:preview,session!=null&&!session.finished,!playing);
 }
 void start(String id)throws Exception{
  if(id.isEmpty()&&(on||liveStartPending()))return;
  startWith(runtimePrefs(),id);
 }
 void startWith(JSONObject selection,String id)throws Exception{
  if(compatibilityBusy)throw new IOException("호환 정보 저장이 끝난 뒤 사운드를 켜주세요");
  if(installedVehicle.candidate&&!vehicleHardware)throw new IOException("이 차량의 연결 프로필을 준비 중입니다. 저장소에서 호환 정보를 저장해 주세요");
  boolean live=id.isEmpty(),real=inputMode.equals("vehicle")&&live;
  if(real)activateVehicleInput();
  if(session!=null&&!session.finished){session.close();if(!session.await())throw new IOException("이전 출력 정리 확인 필요");}
  session=null;
  if(packChecks.get()>0||!library.pack.available()){
   if(!live||packChecks.get()==0&&wakeUntil<0)throw new IOException(library.pack.detail);
   powerAfterPack=true;loading=true;requestedPreview="";status="음원팩 확인 후 재생";publishState();return;
  }
  if(live||id.equals("@rev")){
   String key=AudioSelection.key(selection);long packRevision=library.pack.revision;
   if(packRevision==loadingPackRevision&&key.equals(loadingLiveKey)){
    requestedPreview=id;playAfterLoad=true;loading=true;status="음원 준비 후 재생";publishState();return;
   }
   if(canReuseMixer(key)){mixer.restart();preparedLiveKey=null;startPrepared(mixer,id,real,0);return;}
   if(packRevision==preparedPackRevision&&key.equals(preparedLiveKey)&&mixer!=null){
    preparedLiveKey=null;startPrepared(mixer,id,real,0);return;
   }
  }
  queueMixer(selection,id,false);
 }
 void queueMixer(JSONObject selection,final String id,final boolean replacing)throws Exception{queueMixer(selection,id,replacing,false);}
 void queueMixer(JSONObject selection,final String id,final boolean replacing,final boolean warmOnly)throws Exception{
  queueMixer(selection,id,replacing,warmOnly,false);
 }
 private void queueMixer(JSONObject selection,final String id,final boolean replacing,boolean warmOnly,boolean background)throws Exception{
  final JSONObject selected=LabLibrary.copy(selection);
  final long revision=++loadRevision,epoch=cancellationEpoch,packRevision=library.pack.revision;
  final boolean real=inputMode.equals("vehicle")&&id.isEmpty();
  final String liveKey=id.isEmpty()||id.equals("@rev")?AudioSelection.key(selected):null;
  // Decoding/native PCM preparation can trigger long Dalvik collections; keep old audio stopped.
  if(session!=null&&!session.finished){session.close("사운드 구성 준비");if(!session.await())throw new IOException("이전 출력 정리 중");}session=null;on=false;
  loadingLiveKey=liveKey;loadingPackRevision=packRevision;preparedLiveKey=null;
  requestedPreview=id;playAfterLoad=!warmOnly;loading=!background;loadStarted=SystemClock.elapsedRealtime();
  status=background?(warmOnly?"시동 음원 준비 중 · 꺼짐":"시동 음원 준비 중 · 자동 시작 예정"):"음원 준비 중 · 조작 가능";publishState();
  loadWork.execute(new Runnable(){public void run(){LabMixer built=null;Exception failure=null;final long started=SystemClock.elapsedRealtime();try{
   if(revision!=loadRevision||epoch!=cancellationEpoch)return;
   library.beginLoad(new LabLibrary.LoadGuard(){public boolean current(){return revision==loadRevision&&epoch==cancellationEpoch;}});
   try{built=new LabMixer(library,selected,id.equals("@rev")?"":id);Profile profile=new Profile();if(profile.matches&&!profile.verifyFramework().optBoolean("ok"))throw new IOException("차량의 순정 프레임워크 확인 실패");}finally{library.endLoad();}
  }catch(Exception e){failure=e;}catch(OutOfMemoryError exhausted){failure=new IOException("음원 준비 메모리 부족 · 다시 시도하세요");}final LabMixer next=built;final Exception error=failure;control.execute(new Runnable(){public void run(){
   if(revision!=loadRevision||epoch!=cancellationEpoch)return;
   boolean play=playAfterLoad;String target=requestedPreview;
   loading=false;loadStarted=-1;loadingLiveKey=null;playAfterLoad=false;
   if(error!=null||packRevision!=library.pack.revision||!library.pack.available()){
    stop("음원 준비 실패 · "+(error==null?library.pack.detail:error.getMessage()));publishState();return;
   }
   if(!play){
    configureMixer(next);preparedLiveKey=liveKey;preparedPackRevision=packRevision;
    status="음원 준비 완료 · 꺼짐";publishState();return;
   }
   if(target.equals("@rev")&&!rev.active){status="REV 종료";publishState();return;}
   if(replacing&&session!=null&&!session.finished&&session.active.get()){
    configureMixer(next);status="재생 중";publishState();return;
   }
   if(target.isEmpty()&&inputMode.equals("vehicle")&&autoStartRequested&&!isVehicleSignalReady()&&wakeUntil>SystemClock.elapsedRealtime()){
    configureMixer(next);preparedLiveKey=liveKey;preparedPackRevision=packRevision;
    status="차량 신호 대기 · 자동 시작 예정";publishState();return;
   }
   if(target.isEmpty())autoStartRequested=false;
   try{startPrepared(next,target,inputMode.equals("vehicle")&&target.isEmpty(),SystemClock.elapsedRealtime()-started);}catch(Exception e){stop("음원 준비 실패 · "+e.getMessage());publishState();}
  }});}});
 }
 private void configureMixer(LabMixer next){
  next.controls(prefs);next.view.interior="interior".equals(prefs.optString("soundView","interior"));
  next.master=master;next.muted=muted;next.state(rpm,pedal,gear,ignition,.02,1);
  mixer=next;mixerPackRevision=library.pack.revision;library.active(next);
 }
 boolean canReuseMixer(String key){return !loading&&mixer!=null&&mixer.ready&&mixer.preview.isEmpty()&&mixer.assetKey.equals(key)&&mixerPackRevision==library.pack.revision&&library.pack.available();}
 private void startPrepared(LabMixer next,String id,boolean real,long prepareMs)throws Exception{
  if(!next.ready||((id.isEmpty()||id.equals("@rev"))&&(!next.preview.isEmpty()||!next.assetKey.equals(AudioSelection.key(runtimePrefs())))))throw new IOException("선택한 전체 음원 준비 상태가 다릅니다");
  if(!id.isEmpty()&&!id.equals("@rev")){
   rpm=next.idleRpm+(next.maxRpm-next.idleRpm)*.45;pedal=.65;gear=2;ignition=true;
  }
  if(id.equals("@rev")){rev.rpm=Math.max(RevInput.IDLE_RPM,rev.rpm);rpm=rev.rpm;pedal=rev.pedal;brake=rev.brake;gear=rev.gear;ignition=true;}configureMixer(next);preview=id;on=id.isEmpty()||id.equals("@rev");
  session=new PortSession(this,real,on);session.prepareMs=prepareMs;
  context.startService(new Intent(context,PortService.class));
  status=id.equals("@rev")?"REV 모드 · 공회전":on?"차량 연결·출력 준비 중":"개별 미리듣기 · 3초";
  final PortSession prepared=session;control.execute(new Runnable(){public void run(){if(session==prepared&&prepared.active.get())prepared.start();else prepared.close();}});publishState();
 }
 void stopSelection(String reason)throws Exception{stop(reason);if(session!=null&&!session.finished&&!session.await())throw new IOException("이전 출력 정리 중 · 다시 선택하세요");session=null;}
 void stop(String reason){rev.cancel();if(savePending)save();loadRevision++;loadingLiveKey=null;playAfterLoad=false;powerAfterPack=false;loading=false;loadStarted=-1;on=false;preview="";status=reason;if(session!=null)session.close(reason);}
 void activateVehicleInput(){activateVehicleInput(true);}
 private void activateVehicleInput(boolean startService){
  if(inputRequested||!vehicleHardware)return;
  inputRequested=true;if(runtimeLog==null)runtimeLog=new SoundLog(context);
  if(startService)context.startService(new Intent(context,PortService.class));
  ensureVehicleInput();
 }
 void requestStartupPreparation(){requestStartupPreparation(false,false);}
 void requestStartupPreparation(final boolean startService,final boolean allowAutoStart){control.execute(new Runnable(){public void run(){
  if(allowAutoStart){
   userStopped=false;
   if(autoStartEnabled&&!on&&!loading&&!rev.active)autoStartRequested=true;
  }
  activateVehicleInput(startService);
  armWakeWindow();
  advanceStartup();
 }});}
 private boolean isVehicleSignalReady(){
  VehicleReader r=vehicleReader;
  return r!=null&&!r.finished&&r.signals.audioReady(SignalClock.INSTANCE);
 }
 private boolean armWakeWindow(){
  if(wakeUntil>=0)return false;
  wakeUntil=SystemClock.elapsedRealtime()+WAKE_WINDOW_MS;wakeRetried=false;
  return true;
 }
 private void advanceStartup(){
  if(wakeUntil<0&&!powerAfterPack&&!autoStartRequested)return;
  long now=SystemClock.elapsedRealtime();nextWakeCheck=now+250;
  if(!libraryReady){
   if(wakeUntil>now){initializeLibrary();return;}
   wakeUntil=-1;autoStartRequested=false;
   if(powerAfterPack){stop("음원 자료 연결을 확인하세요");publish();}
   return;
  }
  if(packChecks.get()>0)return;
  if(!library.pack.available()){
   if(wakeUntil>now&&!wakeRetried){
    if(library.pack.hasReadableCandidate()){wakeRetried=true;beginStorageCheck(false,null);}
    return;
   }
   wakeUntil=-1;autoStartRequested=false;
   if(powerAfterPack){stop("음원팩 준비 실패 · "+library.pack.detail);publish();}
   return;
  }
  try{
   if(powerAfterPack){wakeUntil=-1;powerAfterPack=false;autoStartRequested=false;loading=false;start("");return;}
   if(on||rev.active){wakeUntil=-1;autoStartRequested=false;return;}
   if(loading||loadingLiveKey!=null||session!=null&&!session.finished)return;
   JSONObject selection=runtimePrefs();
   String key=AudioSelection.key(selection);
   boolean prepared=preparedPackRevision==library.pack.revision&&key.equals(preparedLiveKey)&&mixer!=null&&mixer.ready;
   boolean wantAuto=autoStartRequested&&autoStartEnabled&&!userStopped;
   if(wantAuto){
    boolean real=inputMode.equals("vehicle");
    if(prepared){
     if(!real||isVehicleSignalReady()){
      wakeUntil=-1;autoStartRequested=false;preparedLiveKey=null;
      startPrepared(mixer,"",real,0);return;
     }
     if(wakeUntil>now){status="차량 신호 대기 · 자동 시작 예정";return;}
     wakeUntil=-1;autoStartRequested=false;return;
    }
    queueMixer(selection,"",false,false,true);
    return;
   }
   wakeUntil=-1;autoStartRequested=false;
   if(!prepared)queueMixer(selection,"",false,true,true);
  }catch(Exception failure){wakeUntil=-1;autoStartRequested=false;status="음원 준비 실패 · "+failure.getMessage();publish();}
 }
 void exportCompatibility()throws Exception{
  if(on||loading||rev.active||session!=null&&!session.finished||packChecks.get()>0)throw new IOException("사운드와 REV를 끄고 음원 확인이 끝난 뒤 저장해 주세요");
  if(compatibilityBusy)return;compatibilityBusy=true;status="호환 정보 저장 중";
  packWork.execute(new Runnable(){public void run(){String result;try{result="호환 정보 저장 완료\n"+CompatibilityReport.write(context).getAbsolutePath();}catch(Exception e){result="호환 정보 저장 실패 · "+e.getClass().getSimpleName();}final String notice=result;control.execute(new Runnable(){public void run(){compatibilityBusy=false;status=notice;noticeId++;noticeText=notice;publish();}});}});
 }
 void requestVehicleInput(){if(vehicleHardware)requestStartupPreparation(true,false);}
 void ensureVehicleInput(){if(!inputRequested||vehicleReader!=null&&!vehicleReader.finished||SystemClock.elapsedRealtime()<nextInputAttempt)return;nextInputAttempt=SystemClock.elapsedRealtime()+(wakeUntil>=0?1000:3000);VehicleReader next=new VehicleReader(runtimeLog,context,activePlatform);vehicleReader=next;next.start();}
 void stopVehicleInput(){control.execute(new Runnable(){public void run(){inputRequested=false;VehicleReader r=vehicleReader;if(r!=null)r.close();}});}
 void saveSoon(){savePending=true;saveAfter=SystemClock.elapsedRealtime()+300;}
 void publishControls(){try{snapshot.put("soundView",prefs==null?"interior":prefs.optString("soundView","interior"));snapshot.put("eShift",Ioniq5VirtualRpmModel.eShiftEnabled);snapshot.put("evolution",EvolutionSynth.enabled);snapshot.put("autoStart",autoStartEnabled);snapshot.put("master",master).put("muted",muted).put("commandRevision",commandRevision);for(String ch:new String[]{"engine","exhaust"}){JSONObject bus=snapshot.optJSONObject(ch);if(bus!=null&&prefs!=null)bus.put("volume",prefs.optDouble(ch+"Volume"));}JSONArray fx=snapshot.optJSONArray("effects");JSONObject settings=prefs==null?null:prefs.optJSONObject("effects");if(fx!=null&&settings!=null)for(int i=0;i<fx.length();i++){JSONObject f=fx.getJSONObject(i),v=settings.optJSONObject(f.optString("id"));if(v!=null)for(String field:new String[]{"volume","intensity","frequency","length","sampleLength"})if(v.has(field))f.put(field,v.opt(field));}publishState();}catch(Exception ignored){}}
 void tick(){try{
  if(loading&&loadStarted>=0&&SystemClock.elapsedRealtime()-loadStarted>60000){stop("음원 준비 시간 초과 · 사운드를 다시 켜세요");publish();}
  ensureVehicleInput();if((wakeUntil>=0||powerAfterPack||autoStartRequested)&&SystemClock.elapsedRealtime()>=nextWakeCheck)advanceStartup();if(savePending&&SystemClock.elapsedRealtime()>=saveAfter)save();
  PortSession s=session;if(s!=null&&s.finished){rev.cancel();loadRevision++;loadingLiveKey=null;playAfterLoad=false;loading=false;loadStarted=-1;on=false;preview="";status=s.message;session=null;s=null;}
  long now=SystemClock.elapsedRealtimeNanos();VehicleReader live=vehicleReader;
  SignalState.Snapshot input=live==null||live.finished?null:live.signals.snapshot(SignalClock.INSTANCE);
  LiveModel.Snapshot motion=live==null||live.finished?null:live.motion(now);
  boolean real=inputMode.equals("vehicle")&&preview.isEmpty()&&!rev.active;
  if(real){
   if(motion!=null&&(lastForwardEngagement!=motion.forwardEngagement||lastGearObservationEpoch!=motion.gearObservationEpoch||gearChanges.last>=0&&(now<gearChanges.last||now-gearChanges.last>=LiveModel.DYNAMIC_TTL_NS))){lastForwardEngagement=motion.forwardEngagement;lastGearObservationEpoch=motion.gearObservationEpoch;gearChanges.reset();if(mixer!=null&&(s==null||!s.vehicleInput))mixer.resetGearObservation();}
   gearChanges.accept(input!=null&&input.ready?observedGear(motion):null,now);gear=motion==null?0:motion.soundGear;
   if(input!=null&&input.ready){rpm=input.rpm;pedal=input.pedal/100;ignition=true;}
  }
  if(rev.active){int guard=vehicleHardware?revParkState(motion):0;if(guard!=lastRevGuard){lastRevGuard=guard;if(runtimeLog!=null)runtimeLog.event("rev_guard_state",new JSONObject().put("guard",guard==0?"parked":guard==1?"moving_or_drive":"input_unavailable").put("speedKph",motion==null?JSONObject.NULL:motion.speedKph).put("gear",motion==null?JSONObject.NULL:motion.gear));}if(guard==1){boolean restore=rev.restoreLive;stop("REV 모드 종료 · 차량 이동 또는 주행 기어");if(restore)start("");publishState();return;}if(guard==2)rev.releasePedals();rev.step(SystemClock.elapsedRealtime(),mixer==null?800:mixer.idleRpm,mixer==null?7000:mixer.maxRpm);rpm=rev.rpm;pedal=rev.pedal;brake=rev.brake;gear=rev.gear;ignition=true;if(!loading)status=guard==2?"REV · 정차 신호 확인 중 · 가속 해제":rev.braking?"REV Brake · 가상 감속":rev.accelerating?"REV · 가속 60% · 자동 변속":rev.rpm>RevInput.IDLE_RPM+100?"REV · 가상 감속":"REV 모드 · 공회전";}
  if(s!=null&&!s.finished){
   if(mixer!=null){mixer.master=master;mixer.muted=muted;if(!s.vehicleInput){gearChanges.reset();mixer.motion(null,null,false);mixer.state(rpm,pedal,gear,ignition,controlPacer.elapsed,1);}}
   // Live RPM/pedal/motion are applied from validated cache publications by the PCM owner.
   // The serialized UI/controller continues diagnostics and REV, but cannot delay live control.
  }
  if(runtimeLog!=null||s!=null)recordMotion(s,input,now);
  if(SystemClock.elapsedRealtime()-lastPublish>=250){lastPublish=SystemClock.elapsedRealtime();publishState();}
 }catch(Exception e){stop("출력 오류 · "+e.getMessage());publish();}}
 String gearLabel(){VehicleReader r=vehicleReader;if(inputMode.equals("vehicle")&&r!=null)return r.gearLabel(SystemClock.elapsedRealtimeNanos());return gear<0?"R":gear==0?"N":gear+"단";}
 JSONObject runtimePrefs()throws JSONException{JSONObject p=LabLibrary.copy(prefs);p.put("carId",carId).put("renderMode","granular");JSONObject all=carData.optJSONObject("runtimeEffects"),defaults=all==null?null:all.optJSONObject(configurationId),factory=carData.getJSONObject("factories").getJSONObject(configurationId).getJSONObject("effects");for(String id:LabMixer.IDS)StockSelection.runtime(p.getJSONObject("effects").getJSONObject(id),factory.getJSONObject(id),defaults==null?null:defaults.optJSONObject(id));return p;}

 JSONObject resolved(String id)throws JSONException{if(!custom){JSONObject all=config.optJSONObject("resolvedEffects");if(all!=null&&all.optJSONObject(id)!=null)return all.getJSONObject(id);}JSONArray ps=new JSONArray(),fs=new JSONArray();for(JSONObject p:library.profiles.values()){String ch=p.optString("channel"),wanted=id.equals("turbo")?"Turbo":id.equals("transmission")?"Transmission":id.equals("supercharger")?"Super":"";if(!wanted.isEmpty()&&ch.startsWith(wanted)||id.equals("ev")&&p.optBoolean("electric"))ps.put(p.getString("id"));}String cat=id.equals("pops")||id.equals("antilag")?"backfire":id.equals("ev")?"evReverse":id;for(JSONObject f:library.files.values())if(cat.equals(f.optString("category")))fs.put(f.getString("id"));return new JSONObject().put("profileIds",ps).put("assetIds",fs).put("supported",ps.length()+fs.length()>0).put("reason",custom?"자유 조합 · 가상 연출":"확보 연결 없음");}
 private boolean knownEffectSource(String family,String kind,String value){
  JSONObject meta=kind.equals("profile")?library.profiles.get(value):library.files.get(value);if(meta==null)return false;
  if(kind.equals("profile")){String channel=meta.optString("channel"),wanted=family.equals("turbo")?"Turbo":family.equals("transmission")?"Transmission":family.equals("supercharger")?"Super":"";return family.equals("ev")?meta.optBoolean("electric"):wanted.length()>0&&channel.startsWith(wanted);}
  String category=family.equals("pops")||family.equals("antilag")?"backfire":family.equals("ev")?"evReverse":family;return category.equals(meta.optString("category"))||family.equals("shift")&&"backfire".equals(meta.optString("category"));
 }
 private boolean hasKnownEffectSelection(String family,JSONObject selected){return StockSelection.present(selected,"profileId")&&knownEffectSource(family,"profile",selected.optString("profileId"))||StockSelection.present(selected,"assetId")&&knownEffectSource(family,"asset",selected.optString("assetId"));}
 private void addRetainedEffectChoices(JSONArray choices,JSONObject selected,String family)throws JSONException{
  JSONObject numbering=library.data.optJSONObject("effectNumbers"),numbers=numbering==null?null:numbering.optJSONObject(family);
  for(String kind:new String[]{"profile","asset"}){String field=kind+"Id";if(selected.isNull(field))continue;String value=selected.optString(field,"");if(value.length()==0)continue;if(!knownEffectSource(family,kind,value)){selected.put("stockSelected",false);continue;}if(hasChoice(choices,value))continue;int number=numbers==null?choices.length()+1:numbers.optInt(value,choices.length()+1);choices.put(new JSONObject().put("id",value).put("kind",kind).put("number",number).put("retained",true).put("label","저장된 선택 · "+number+"번"));}
 }

 JSONArray channelChoices(String channel)throws JSONException{
  JSONArray out=new JSONArray();if(custom){int n=0;for(JSONObject p:library.profiles.values())if((channel.equals("engine")?"Engine":"Exhaust").equals(p.optString("channel")))out.put(new JSONObject().put("id",p.getString("id")).put("number",++n).put("label",n+"번"));}
  else{JSONObject factory=carData.getJSONObject("factories").getJSONObject(configurationId);String stock=factory.isNull(channel+"ProfileId")?"":factory.optString(channel+"ProfileId");JSONArray options=config.optJSONArray(channel+"Options");boolean stockFound=false;
   if(options!=null)for(int i=0;i<options.length();i++){JSONObject o=options.getJSONObject(i);String id=o.getString("profileId"),label="";JSONArray levels=o.optJSONArray("levels");if(id.equals(stock)){label="Stock";stockFound=true;}else if(contains(levels,"Street")||contains(levels,"Sport"))label="Tuned";else if(contains(levels,"Race"))label="Race";out.put(new JSONObject().put("id",id).put("number",i+1).put("label",(i+1)+"번 "+label));}
   // Some old comparison catalogs omitted the authenticated authored Stock ID.
   // Append it so existing option numbers keep their identity.
   if(!stockFound&&stock.length()>0&&library.profiles.containsKey(stock)){int number=out.length()+1;out.put(new JSONObject().put("id",stock).put("number",number).put("label",number+"번 Stock"));}
  }if(!custom&&prefs!=null&&!prefs.isNull(channel+"ProfileId")){String retained=prefs.optString(channel+"ProfileId","");JSONObject source=library.profiles.get(retained);String expected=channel.equals("engine")?"Engine":"Exhaust";if(source!=null&&expected.equals(source.optString("channel"))&&!hasChoice(out,retained)){int number=out.length()+1;out.put(new JSONObject().put("id",retained).put("number",number).put("retained",true).put("label",number+"번 저장된 선택"));}}return out;
 }

 private Integer observedGear(LiveModel.Snapshot m){
  if(m==null)return null;
  if(m.currentGear!=null)return m.currentGear;
  if(activePlatform!=null&&activePlatform.modeledForwardGears>0&&Ioniq5VirtualRpmModel.eShiftEnabled&&m.soundGear>=1)return Integer.valueOf(m.soundGear);
  return null;
 }
 JSONObject stateModel()throws JSONException{
  boolean real=inputMode.equals("vehicle")&&preview.isEmpty()&&!rev.active;PortSession s=session;long now=SystemClock.elapsedRealtimeNanos();VehicleReader r=vehicleReader;boolean live=real&&r!=null&&!r.finished;LiveModel.Snapshot m=live?r.motion(now):null;boolean ready=!real||live&&r.signals.snapshot(SignalClock.INSTANCE).ready;Integer liveGearValue=observedGear(m);
  JSONObject j=new JSONObject().put("on",on).put("status",status).put("rpm",ready?rpm:JSONObject.NULL).put("pedal",ready?pedal:JSONObject.NULL).put("gear",real?liveGearValue==null?JSONObject.NULL:liveGearValue:gear).put("gearLabel",rev.active?gear+" · REV":real?m==null||m.gear==null?"미수신":r.gearLabel(now):gearLabel()).put("brake",real?JSONObject.NULL:brake).put("ignition",ready?ignition:JSONObject.NULL).put("vehicleInputActive",inputRequested).put("vehicleInputStatus",r==null?"차량 연결 준비":r.status).put("source",real?"vehicle":"simulated").put("ready",ready).put("inputMode",inputMode).put("loading",loading).put("revActive",rev.active).put("revMode",rev.active).put("revAccelerating",rev.accelerating).put("revBraking",rev.braking).put("revShifting",rev.shifting).put("preview",preview).put("idleRpm",rev.active?RevInput.IDLE_RPM:mixer==null?800:mixer.idleRpm).put("maxRpm",mixer==null?7500:mixer.maxRpm);
  if(real&&activePlatform!=null){
   j.put("rpmOrigin",activePlatform.input.rpmSource);
   j.put("soundGearOrigin",activePlatform.input.gearSource);
   j.put("soundGear",m==null?JSONObject.NULL:m.soundGear);
  }
  j.put("speedKph",m==null||m.speedKph==null?JSONObject.NULL:m.speedKph).put("speedAgeMs",m==null?-1:m.speedAgeMs).put("brakePressureBar",m==null||m.brakeBar==null?JSONObject.NULL:m.brakeBar).put("brakeAgeMs",m==null?-1:m.brakeAgeMs).put("brakeReferenceOnly",true).put("brakeIsPedalPosition",false).put("gearAgeMs",m==null?-1:m.gearAgeMs).put("currentGear",m==null||m.currentGear==null?JSONObject.NULL:m.currentGear).put("gearChangeLabel",rev.active?(rev.shifting?"REV 변속 중":"REV 자동 변속"):!real?"가상":liveGearValue==null?"미수신":gearChanges.label(now)).put("gearChangeSource",real?(m!=null&&m.currentGear==null&&liveGearValue!=null?"modeled_gear_transition":"received_current_gear_transition"):"simulated").put("gearChangeSequence",gearChanges.sequence).put("gearChangeDirection",liveGearValue==null?"none":gearChanges.direction()).put("gearChangeFrom",gearChanges.at<0?JSONObject.NULL:gearChanges.from).put("gearChangeTo",gearChanges.at<0?JSONObject.NULL:gearChanges.to).put("gearChangeAgeMs",gearChanges.at<0?-1:(now-gearChanges.at)/1000000L).put("motionContext",mixer==null?"unknown":mixer.motionContext()).put("observedAtNs",now);
  return j;
 }
 void recordMotion(final PortSession s,SignalState.Snapshot input,long now){
  final SoundLog log=s!=null&&s.log!=null?s.log:runtimeLog;if(log==null||now-lastMotionLog<2000000000L&&lastLoggedGearChange==gearChanges.sequence||!motionLogPending.compareAndSet(false,true))return;
  try{VehicleReader live=vehicleReader;final JSONObject data=live!=null&&input!=null?live.diagnostics(input):new JSONObject();data.put("playbackState",stateModel()).put("maxControlGapMs",controlPacer.maxGapNs/1e6).put("coalescedControlTicks",controlPacer.coalesced);if(library!=null)data.put("preparedPcmBytes",library.prepared.bytes()).put("preparedHits",library.prepared.hits).put("preparedMisses",library.prepared.misses);if(s!=null)data.put("render",s.diagnostics());lastMotionLog=now;lastLoggedGearChange=gearChanges.sequence;packWork.execute(new Runnable(){public void run(){try{log.event("runtime_state",data);}finally{motionLogPending.set(false);}}});}catch(Exception e){motionLogPending.set(false);}
 }

 void publishState(){try{snapshot.put("commandRevision",commandRevision);snapshot.put("soundView",prefs==null?"interior":prefs.optString("soundView","interior"));snapshot.put("eShift",Ioniq5VirtualRpmModel.eShiftEnabled);snapshot.put("evolution",EvolutionSynth.enabled);snapshot.put("autoStart",autoStartEnabled);snapshot.put("noticeId",noticeId).put("noticeText",noticeText).put("presetNumber",presetNumber);snapshot.put("state",stateModel());if(library!=null)snapshot.put("storage",storageModel());snapshot=snapshot;engineStatus=new EngineStatus(on&&!loading,loading&&(on||liveStartPending()),status,null);}catch(Exception ignored){}}
 void publish(){try{JSONObject m=new JSONObject();m.put("compatibility",installedVehicle.observation);m.put("presets",presets.model()).put("presetNumber",presetNumber).put("noticeId",noticeId).put("noticeText",noticeText);m.put("soundView",prefs==null?"interior":prefs.optString("soundView","interior")).put("eShift",Ioniq5VirtualRpmModel.eShiftEnabled).put("evolution",EvolutionSynth.enabled).put("autoStart",autoStartEnabled).put("renderMode","granular");m.put("commandRevision",commandRevision);m.put("brands",library==null?new JSONArray():library.data.optJSONArray("brands"));m.put("vehicles",vehicles);m.put("selectedCarId",carId);m.put("selectedCar",vehicle);m.put("profileSlot",slot);m.put("configurationId",configurationId);m.put("configurations",carData==null?new JSONArray():carData.optJSONArray("configurations"));m.put("customMode",custom);m.put("master",master);m.put("muted",muted);JSONArray fx=new JSONArray();if(prefs!=null){for(String ch:new String[]{"engine","exhaust"})m.put(ch,new JSONObject().put("profileId",prefs.opt(ch+"ProfileId")).put("volume",prefs.optDouble(ch+"Volume",1)).put("enabled",prefs.optBoolean(ch+"Enabled")).put("choices",channelChoices(ch)));String[] labels={"터보 회전음","블로오프음","백파이어음","팝앤뱅·감속 버블링","안티랙","변속음 · 크랙","변속기 와인음","슈퍼차저 회전음","리미터","전기차 모터·감속·후진"};for(int i=0;i<LabMixer.IDS.length;i++){String id=LabMixer.IDS[i];JSONObject s=LabLibrary.copy(prefs.getJSONObject("effects").getJSONObject(id)),r=resolved(id);JSONArray choices=new JSONArray();JSONObject stock=carData.getJSONObject("factories").getJSONObject(configurationId).getJSONObject("effects").getJSONObject(id);JSONObject runtime=carData.optJSONObject("runtimeEffects");runtime=runtime==null?null:runtime.optJSONObject(configurationId);runtime=runtime==null?null:runtime.optJSONObject(id);String stockId=StockSelection.present(stock,"assetId")?stock.optString("assetId"):stock.optString("profileId","");JSONObject source=library.files.get(stockId);if(source==null)source=library.profiles.get(stockId);String stockLabel=runtime!=null&&runtime.optBoolean("stockMaterialUnavailable")?"음원 미확보":StockSelection.hasAudio(stock,runtime)?source==null?"기본 연결":source.optString("sampleId",source.optString("bank","기본 연결")):"기본 음원 없음";choices.put(new JSONObject().put("id","@stock").put("kind","stock").put("label","Stock ("+stockLabel+")"));s.put("stockSelected",StockSelection.selected(s,stock,runtime));int number=0;for(String kind:new String[]{"profile","asset"}){JSONArray ids=r.optJSONArray(kind+"Ids");if(ids!=null)for(int j=0;j<ids.length();j++){String value=ids.getString(j);JSONObject numbering=library.data.optJSONObject("effectNumbers");JSONObject familyNumbers=numbering==null?null:numbering.optJSONObject(id);int stableNumber=familyNumbers==null?number+1:familyNumbers.optInt(value,number+1);number=stableNumber;choices.put(new JSONObject().put("id",value).put("kind",kind).put("number",stableNumber).put("label",stableNumber+"번"));}}addRetainedEffectChoices(choices,s,id);s.put("id",id).put("label",labels[i]).put("choices",choices).put("supported",r.optBoolean("supported")||hasKnownEffectSelection(id,s)).put("reason",r.optBoolean("supported")?r.optString("reason"):hasKnownEffectSelection(id,s)?"저장된 음원 · 사용자 선택":r.optString("reason"));fx.put(s);}}
 m.put("effects",fx);m.put("state",stateModel());if(library!=null)m.put("storage",storageModel());byte[] payload=StudioWire.encode(StudioWire.layout(m),true);snapshot=m;layoutPayload=payload;layoutRevision++;engineStatus=new EngineStatus(on&&!loading,loading&&(on||liveStartPending()),status,null);}catch(Exception e){try{snapshot=new JSONObject().put("state",new JSONObject().put("status",status+" · "+e.getMessage()).put("loading",loading));}catch(Exception ignored){}}}
 static int revParkState(LiveModel.Snapshot m){if(m==null)return 2;if(m.speedKph!=null&&m.speedKph>0||m.gear!=null&&!m.gear.equals("P")&&!m.gear.equals("N"))return 1;return m.speedKph!=null&&m.gear!=null?0:2;}
 boolean stationaryForRev(){if(!vehicleHardware)return true;VehicleReader r=vehicleReader;if(r==null||r.finished)return false;LiveModel.Snapshot m=r.motion(SystemClock.elapsedRealtimeNanos());return revParkState(m)==0;}
 // The dashboard uses explicit desired power, never a stale toggle or a saved ON flag.
 interface PowerCompletion {void done(String outcome);}
 void performancePower(final boolean desired,final String id,final long issued,final PowerCompletion completion){
  control.execute(new Runnable(){public void run(){String outcome="REQUESTED";try{
   if(!PowerControlContract.fresh(issued,SystemClock.elapsedRealtime()))outcome="EXPIRED";
   else{int claim=PowerRequestLedger.claim(context,id);if(claim==PowerRequestLedger.DUPLICATE)outcome="DUPLICATE";
    else if(claim!=PowerRequestLedger.NEW)outcome="BLOCKED";
    else if(desired&&on)outcome="UNCHANGED";
    else{if(desired&&vehicleHardware){activateVehicleInput();armWakeWindow();}else if(!desired){cancellationEpoch++;PortSession active=session;if(active!=null)active.close("전원 OFF 또는 미리듣기 종료 요청");}act("power",new JSONObject().put("on",desired));commandRevision++;}}
  }catch(Exception error){status="전원 변경 실패 · "+error.getMessage();outcome="ERROR";}
  publishState();completion.done(outcome);
  }});
 }
 void protectedToggle(final String id,final long issued){control.execute(new Runnable(){public void run(){String result;try{if(!PowerControlContract.fresh(issued,SystemClock.elapsedRealtime()))result="EXPIRED";else{int claim=PowerRequestLedger.claim(context,id);if(claim==PowerRequestLedger.DUPLICATE)result="DUPLICATE";else if(claim!=PowerRequestLedger.NEW)result="BLOCKED_CLEANUP";else if(session!=null&&!session.finished&&!on)result="BLOCKED_CLEANUP";else{boolean before=on||liveStartPending();act("power",new JSONObject());result=before?"OFF_REQUESTED":"ON_REQUESTED";}}}catch(Exception e){result="BLOCKED_CLEANUP";status=e.getMessage();}publishState();PowerControlContract.result(context,id,issued,result,engineStatus);}});}
 interface PackCallback{void done(JSONObject receipt,Exception error);}
 JSONObject storageModel()throws JSONException{return library.pack.model().put("checking",library.pack.checking||packChecks.get()>0);}
 void beginStorageCheck(final boolean force,final PackCallback callback){packChecks.incrementAndGet();final SoundPack pack=library.pack;pack.checking=true;pack.status="음원팩 검사 중";publishState();packWork.execute(new Runnable(){public void run(){JSONObject result=null;Exception problem=null;try{String previous=context.getSharedPreferences("studio081storage",0).getString("verified",null);result=pack.verify(force,previous==null?null:new JSONObject(previous));if(result.optBoolean("fullHashVerifiedNow",true)||result.optInt("catalogReferences",0)<=0){result.put("catalogReferences",library.verifyPackCatalog());context.getSharedPreferences("studio081storage",0).edit().putString("verified",result.toString()).commit();}}catch(Exception e){problem=e;pack.invalidate("음원팩 검사 실패",e.getMessage());}final JSONObject receipt=result;final Exception error=problem;control.execute(new Runnable(){public void run(){packChecks.decrementAndGet();publishState();if(callback!=null)callback.done(receipt,error);advanceStartup();}});}});}
 void verifyExternalPack(final String location,final PackCallback callback){control.execute(new Runnable(){public void run(){try{if(!initializeLibrary())throw new IOException("앱 카탈로그 준비 실패");stop("설치 음원팩 검사 · 꺼짐");if(session!=null&&!session.finished&&!session.await())throw new IOException("BUSY: 이전 출력 정리가 끝나지 않았습니다");library.pack.select(location);context.getSharedPreferences("studio081storage",0).edit().putString("location",location).commit();beginStorageCheck(true,callback);}catch(Exception e){callback.done(null,e);}}});}

}
