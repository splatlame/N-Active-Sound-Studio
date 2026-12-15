package com.grandeur5w.activesound;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Native API19 studio. No browser renderer, no network UI and no CAN writes. */
public final class StudioActivity extends Activity {
    private static String ui(String value){return EnglishUi.text(value);}
    private static final int BG=0xff000000,PANEL=0xff121212,CARD=0xff1c1c1c;
    private static final int TEXT=0xfff2f0eb,MUTED=0xff999999,ACCENT=0xffaacae6,BORDER=0xff333333;
    private static final String[] PAGES={"드라이브","엔진 · 배기","이벤트 사운드","회전 · 전기 사운드"};
    private final Handler handler=new Handler();
    private StudioImages imageLoader;private ImageView brandLogo;
    private StudioConnection controller;
    private JSONObject model=new JSONObject();
    private FrameLayout screen;
    private LinearLayout root;private FrameLayout footer;private Switch freeSwitch;private View headerActions;private LinearLayout optionsBar;
    private SnapPager pager;
    private TextView liveRpm,livePedal,liveGear,liveSpeed,liveBrake,liveShift,liveStatus,powerText,masterReadout,selectedTitle,pageCaption,statusSummary;
    private Button powerButton,muteButton,storageButton,storageRetry;
    private android.app.Dialog storageDialog;private TextView storageStatus,storageDetail;private LinearLayout storageChoices;private Spinner storageSelector;private String storageChoicesKey="";
    private RpmTrace trace;
    private SeekBar masterSlider;
    private boolean binding,destroyed;
    private int page=0,screenMode=0,screenGeneration;private FrameLayout[] pageHosts;
    private String brandId="",lastKey="";
    private long pendingRevision=-1;private View presetBar;private Button[] presetButtons=new Button[StudioPresets.COUNT];private int selectedPreset=1,presetStyle=-1;private long pendingCompatibilityNotice=-1;private long pendingSaveNotice=-1,loadingRevision=-1;private android.app.Dialog loadingDialog,messageDialog;private volatile boolean revHeld,brakeHeld;private volatile long revToken,brakeToken;private final android.os.HandlerThread holdThread=new android.os.HandlerThread("studio-held-touch");private android.os.Handler holdHandler;
    private final Runnable revPulse=new Runnable(){public void run(){if(!revHeld||destroyed)return;heartbeat("revHold",revToken);holdHandler.postDelayed(this,150);}};
    private final Runnable brakePulse=new Runnable(){public void run(){if(!brakeHeld||destroyed)return;heartbeat("revBrakeHold",brakeToken);holdHandler.postDelayed(this,150);}};
    private void heartbeat(String action,long token){try{controller.dispatch(action,args("token",token));}catch(Exception ignored){}}
    private void releasePedal(boolean braking){if(braking){if(!brakeHeld)return;brakeHeld=false;holdHandler.removeCallbacks(brakePulse);send("revBrakeEnd",args("token",brakeToken));if(brakeButton!=null)brakeButton.setPressed(false);}else{if(!revHeld)return;revHeld=false;holdHandler.removeCallbacks(revPulse);send("revEnd",args("token",revToken));if(revButton!=null)revButton.setPressed(false);}}
    private void releaseRev(){releasePedal(false);releasePedal(true);}
    private View.OnTouchListener revTouch(final boolean braking){return new View.OnTouchListener(){public boolean onTouch(View v,MotionEvent e){int action=e.getActionMasked();if(action==MotionEvent.ACTION_DOWN){if(!state().optBoolean("revMode")||state().optBoolean("loading"))return true;v.getParent().requestDisallowInterceptTouchEvent(true);long token=android.os.SystemClock.elapsedRealtimeNanos();if(braking){brakeToken=token;brakeHeld=true;}else{revToken=token;revHeld=true;}send(braking?"revBrakeStart":"revStart",args("token",token));holdHandler.postDelayed(braking?brakePulse:revPulse,150);v.setPressed(true);return true;}if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){releasePedal(braking);v.setPressed(false);v.getParent().requestDisallowInterceptTouchEvent(false);return true;}return true;}};}
    private void refreshRev(JSONObject s){boolean enabled=s.optBoolean("revMode")&&!s.optBoolean("loading");if(!enabled)releaseRev();if(revModeSwitch!=null){boolean was=binding;binding=true;revModeSwitch.setChecked(s.optBoolean("revMode"));binding=was;}for(Button b:new Button[]{revButton,brakeButton})if(b!=null){b.setEnabled(enabled);b.setAlpha(enabled?1f:.35f);}}

    private final Runnable refresh=new Runnable(){public void run(){if(destroyed)return;refreshLive();handler.postDelayed(this,250);}};

    @Override public void onCreate(Bundle b){
        super.onCreate(b);holdThread.start();holdHandler=new android.os.Handler(holdThread.getLooper());requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,WindowManager.LayoutParams.FLAG_FULLSCREEN);
        imageLoader=new StudioImages(this,handler);controller=StudioClient.connect(this);screen=new FrameLayout(this);screen.setBackgroundColor(BG);setContentView(screen);
        immersive();readModel();buildStudio();
    }
    private void goHome(){android.content.Intent home=new android.content.Intent(android.content.Intent.ACTION_MAIN);home.addCategory(android.content.Intent.CATEGORY_HOME);home.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);try{startActivity(home);}catch(android.content.ActivityNotFoundException e){moveTaskToBack(true);}}
    private void immersive(){getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LAYOUT_STABLE);}
    @Override public void onWindowFocusChanged(boolean focus){super.onWindowFocusChanged(focus);if(focus)immersive();else releaseRev();}
    @Override protected void onResume(){super.onResume();handler.removeCallbacks(refresh);controller.visible(true);handler.post(refresh);}
    @Override protected void onPause(){releaseRev();if(loadingDialog!=null){loadingDialog.dismiss();loadingDialog=null;}handler.removeCallbacks(refresh);controller.visible(false);super.onPause();}
    @Override protected void onDestroy(){releaseRev();destroyed=true;if(holdHandler!=null)holdHandler.removeCallbacksAndMessages(null);holdThread.quitSafely();handler.removeCallbacks(refresh);if(storageDialog!=null)storageDialog.dismiss();if(loadingDialog!=null)loadingDialog.dismiss();if(messageDialog!=null)messageDialog.dismiss();imageLoader.close();controller.close();super.onDestroy();}
    @Override public void onBackPressed(){if(screenMode==2)showBrands();else if(screenMode==1){screenMode=0;buildStudio();}else if(page!=0){setPage(0);}else super.onBackPressed();}

    private void readModel(){try{JSONObject next=controller.model();if(next!=null)model=next;}catch(Exception e){toast(ui("목록을 불러오지 못했어요. ")+ui(e.getMessage()));}}
    private JSONObject state(){return object(model,"state");}
    private boolean audioReady(){JSONObject s=object(model,"storage");return s.optBoolean("ready")&&!s.optBoolean("checking");}
    private JSONObject vehicle(){JSONObject v=model.optJSONObject("selectedCar");if(v!=null)return v;JSONArray all=array(model,"vehicles");String id=model.optString("selectedCarId");for(int i=0;i<all.length();i++){JSONObject r=all.optJSONObject(i);if(r!=null&&id.equals(r.optString("id",r.optString("carId"))))return r;}return new JSONObject();}
    private String vehicleName(){JSONObject v=vehicle();return v.optString("displayName",v.optString("name",model.optString("name","차량을 선택하세요")));}
    private String structuralKey(){return model.optString("selectedCarId")+"/"+model.optString("profileSlot")+"/"+model.optString("configurationId")+"/"+model.optBoolean("customMode");}
    private void send(String action,JSONObject args,boolean rebuild){
        boolean start=action.equals("presetSelect")||action.equals("revMode")&&args!=null&&args.optBoolean("enabled")||action.equals("preview")||action.equals("power")&&(args==null||!args.has("on")||args.optBoolean("on"));
        if(start&&!audioReady()){showStorage();return;}
        try{boolean prepare=action.equals("revMode")&&args!=null&&args.optBoolean("enabled")||action.equals("car")||action.equals("presetSelect")||action.equals("configuration")||action.equals("custom")||action.equals("effectReset")||args!=null&&(action.equals("effect")||action.equals("channel"))&&(args.has("profileId")||args.has("assetId")||args.has("autoStock")||args.has("enabled"));if(prepare){loadingRevision=model.optLong("commandRevision",0)+1;showLoading();}if(rebuild)pendingRevision=model.optLong("commandRevision",0)+1;controller.dispatch(action,args==null?new JSONObject():args);refreshLive();}catch(Exception e){pendingRevision=-1;loadingRevision=-1;if(loadingDialog!=null){loadingDialog.dismiss();loadingDialog=null;}toast(ui("설정을 적용하지 못했어요. ")+ui(e.getMessage()));}
    }
    private void send(String action,JSONObject args){send(action,args,false);}
    private JSONObject args(Object...pairs){JSONObject o=new JSONObject();try{for(int i=0;i+1<pairs.length;i+=2)o.put(String.valueOf(pairs[i]),pairs[i+1]);}catch(Exception ignored){}return o;}

    private View studioWordmark(){
        LinearLayout mark=row();mark.setGravity(Gravity.CENTER_VERTICAL);mark.setContentDescription("N Active Sound Studio");
        ImageView logo=new ImageView(this);brandLogo=logo;logo.setScaleType(ImageView.ScaleType.FIT_CENTER);logo.setContentDescription(ui("홈"));logo.setFocusable(true);logo.setOnClickListener(new View.OnClickListener(){public void onClick(View v){goHome();}});mark.addView(logo,new LinearLayout.LayoutParams(dp(68),dp(30)));loadImage(logo,"images/branding/studio.png");
        statusSummary=null;TextView name=text("ACTIVE SOUND STUDIO",24,TEXT);name.setTypeface(Typeface.create("sans-serif-medium",0));name.setSingleLine(true);name.setEllipsize(android.text.TextUtils.TruncateAt.END);LinearLayout.LayoutParams label=new LinearLayout.LayoutParams(0,-2,1);label.leftMargin=dp(12);mark.addView(name,label);return mark;
    }

    private void buildStudio(){
        screenGeneration++;imageLoader.beginScreen();binding=true;screenMode=0;liveRpm=livePedal=liveGear=liveSpeed=liveBrake=liveShift=liveStatus=powerText=masterReadout=selectedTitle=null;powerButton=muteButton=viewButton=shiftModeButton=evolutionButton=revButton=brakeButton=null;revModeSwitch=autoStartSwitch=null;masterSlider=null;trace=null;screen.removeAllViews();root=column();root.setPadding(0,dp(12),0,dp(8));screen.addView(root,fill());
        LinearLayout header=row();header.setPadding(dp(16),0,dp(16),0);header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(studioWordmark(),new LinearLayout.LayoutParams(0,dp(42),1));
        headerActions=bottomActions();header.addView(headerActions,new LinearLayout.LayoutParams(-2,dp(40)));
        
        storageButton=button("음원 저장소",false);storageButton.setTextSize(11);storageButton.setSingleLine(true);storageButton.setPadding(dp(6),0,dp(6),0);storageButton.setOnClickListener(new View.OnClickListener(){public void onClick(View v){showStorage();}});LinearLayout.LayoutParams storeParams=new LinearLayout.LayoutParams(dp(126),dp(40));storeParams.rightMargin=dp(12);header.addView(storageButton,storeParams);
        Button choose=button("차량 선택",true);choose.setOnClickListener(new View.OnClickListener(){public void onClick(View v){showBrands();}});header.addView(choose,new LinearLayout.LayoutParams(dp(106),dp(40)));
        root.addView(header);gap(root,8);presetBar=buildPresets();root.addView(presetBar,new LinearLayout.LayoutParams(-1,dp(42)));
        optionsBar=row();optionsBar.setPadding(dp(16),0,dp(16),0);optionsBar.setGravity(Gravity.CENTER_VERTICAL);pageCaption=text(page>0?PAGES[page]:"",24,TEXT);pageCaption.setTypeface(Typeface.create("sans-serif-light",0));optionsBar.addView(pageCaption,new LinearLayout.LayoutParams(0,-2,1));
        freeSwitch=toggle("자유 조합",model.optBoolean("customMode"),new Toggle(){public void change(boolean enabled){send("custom",args("enabled",enabled),true);}});freeSwitch.setTextSize(12);freeSwitch.setSingleLine(true);freeSwitch.setSwitchPadding(dp(8));freeSwitch.setMinimumWidth(0);optionsBar.addView(freeSwitch,new LinearLayout.LayoutParams(-2,dp(40)));root.addView(optionsBar,new LinearLayout.LayoutParams(-1,dp(42)));gap(root,8);
        pager=new SnapPager(this);LinearLayout rail=row();pager.addView(rail,new HorizontalScrollView.LayoutParams(-2,-1));
        pageHosts=new FrameLayout[PAGES.length];for(int i=0;i<PAGES.length;i++){pageHosts[i]=new FrameLayout(this);rail.addView(pageHosts[i]);}ensurePage(page);
        root.addView(pager,new LinearLayout.LayoutParams(-1,0,1));footer=new FrameLayout(this);footer.setPadding(dp(16),0,dp(16),0);root.addView(footer,new LinearLayout.LayoutParams(-1,dp(38)));
        buildFooter();lastKey=structuralKey();binding=false;
        pager.restorePage(page);refreshLive();
    }
    /** Retain the attached pager and its measured width while replacing option content. */
    private void refreshPages(){
        if(pageHosts==null||pager==null){buildStudio();return;}
        binding=true;
        int scrollY=0;View old=pageHosts[page].getChildCount()==0?null:pageHosts[page].getChildAt(0);
        if(old instanceof ScrollView)scrollY=old.getScrollY();
        imageLoader.beginScreen();if(brandLogo!=null)loadImage(brandLogo,"images/branding/studio.png");liveRpm=livePedal=liveGear=liveSpeed=liveBrake=liveShift=liveStatus=powerText=masterReadout=selectedTitle=null;powerButton=muteButton=viewButton=shiftModeButton=evolutionButton=revButton=brakeButton=null;revModeSwitch=null;masterSlider=null;trace=null;
        for(FrameLayout host:pageHosts)host.removeAllViews();
        ensurePage(page);if(freeSwitch!=null)freeSwitch.setChecked(model.optBoolean("customMode"));
        final View content=pageHosts[page].getChildAt(0);final int restoreY=scrollY;
        if(content instanceof ScrollView)content.post(new Runnable(){public void run(){if(content.getParent()!=null)((ScrollView)content).scrollTo(0,restoreY);}});
        buildFooter();lastKey=structuralKey();binding=false;pager.restorePage(page);pager.requestLayout();pager.invalidate();refreshLive();
    }
    private void ensurePage(int n){if(pageHosts==null||n<0||n>=PAGES.length||pageHosts[n].getChildCount()>0)return;boolean was=binding;binding=true;try{View content=n==0?homePage():n==1?channelsPage():n==2?effectsPage(new String[]{"bov","backfire","pops","antilag","shift"}):effectsPage(new String[]{"turbo","transmission","supercharger","limiter","ev"});pageHosts[n].addView(content,fill());}finally{binding=was;}}
    private void buildFooter(){ensurePage(page);if(freeSwitch!=null)freeSwitch.setVisibility(page>0?View.VISIBLE:View.GONE);if(headerActions!=null)headerActions.setVisibility(View.VISIBLE);if(headerPower!=null)headerPower.setVisibility(page>0?View.VISIBLE:View.GONE);
        if(presetBar!=null)presetBar.setVisibility(page==0?View.VISIBLE:View.GONE);if(optionsBar!=null)optionsBar.setVisibility(page>0?View.VISIBLE:View.GONE);if(pageCaption!=null)updateText(pageCaption,page>0?PAGES[page]:"");if(footer==null)return;footer.removeAllViews();
        LinearLayout dots=row();dots.setGravity(Gravity.CENTER);for(int i=0;i<PAGES.length;i++){final int n=i;TextView dot=text(i==page?"●":"○",i==page?13:11,i==page?ACCENT:MUTED);dot.setGravity(Gravity.CENTER);dot.setContentDescription(ui(PAGES[i])+ui(" 페이지"));dot.setOnClickListener(new View.OnClickListener(){public void onClick(View v){setPage(n);}});dots.addView(dot,new LinearLayout.LayoutParams(dp(32),dp(34)));}footer.addView(dots,new FrameLayout.LayoutParams(-2,-1,Gravity.CENTER));
    }
    private void setPage(int n){page=Math.max(0,Math.min(PAGES.length-1,n));if(pager!=null)pager.selectPage(page);buildFooter();}
    private View homePage(){
        LinearLayout body=column();body.setPadding(0,0,dp(1),0);LinearLayout top=row();
        FrameLayout hero=new FrameLayout(this);hero.setBackground(shape(PANEL,18,BORDER));hero.setContentDescription(ui("차량 사진 · 차량 선택"));hero.setFocusable(true);hero.setOnClickListener(new View.OnClickListener(){public void onClick(View v){showBrands();}});
        ImageView art=new RoundedPhoto(this);art.setScaleType(ImageView.ScaleType.CENTER_CROP);hero.addView(art,fill());loadImage(art,vehicle().optString("photo"));
        View veil=new View(this);veil.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0xaa000000,0x22000000,0xf2000000}));hero.addView(veil,fill());
        LinearLayout heroText=column();heroText.setPadding(dp(22),dp(16),dp(22),dp(16));
        TextView eyebrow=text("SELECTED SOUND",11,ACCENT);
        heroText.addView(eyebrow);selectedTitle=text(vehicleName(),28,TEXT);selectedTitle.setTypeface(Typeface.create("sans-serif-light",0));selectedTitle.setMaxLines(2);heroText.addView(selectedTitle);
        JSONObject selectedVehicle=vehicle();
        TextView specifications=text(selectedVehicle.optString("vehicleSpec",selectedVehicle.optString("engineSpec","제원 미확인")),14,TEXT);
        specifications.setMaxLines(2);specifications.setShadowLayer(dp(3),0,dp(1),Color.BLACK);
        LinearLayout.LayoutParams specParams=new LinearLayout.LayoutParams(-1,-2);specParams.topMargin=dp(3);
        heroText.addView(specifications,specParams);
        heroText.addView(new View(this),new LinearLayout.LayoutParams(1,0,1));
        LinearLayout profileRow=row();profileRow.addView(smallLabel("사운드 프로필"),new LinearLayout.LayoutParams(0,dp(22),1));profileRow.addView(smallLabel("사운드 구성"),new LinearLayout.LayoutParams(0,dp(22),1));heroText.addView(profileRow);
        LinearLayout selectors=row();JSONArray slots=new JSONArray();slots.put(args("id","default","label","기본"));for(int i=1;i<4;i++)slots.put(args("id","custom"+i,"label",ui("커스텀 ")+i));
        selectors.addView(spinner(slots,model.optString("profileSlot","default"),new Choice(){public void choose(JSONObject r){send("slot",args("id",r.optString("id")),true);}}),new LinearLayout.LayoutParams(0,dp(42),1));
        JSONArray configurations=array(model,"configurations");if(configurations.length()==0)configurations=array(vehicle(),"configurations");
        LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(0,dp(42),1);cp.leftMargin=dp(12);selectors.addView(spinner(configurations,model.optString("configurationId"),new Choice(){public void choose(JSONObject r){send("configuration",args("id",r.optString("id")),true);}}),cp);heroText.addView(selectors);hero.addView(heroText,fill());
        LinearLayout.LayoutParams hp=new LinearLayout.LayoutParams(0,-1,.64f);hp.rightMargin=dp(16);top.addView(hero,hp);
        LinearLayout power=panel();power.setPadding(dp(18),dp(12),dp(18),dp(12));LinearLayout powerHead=row();powerHead.setGravity(Gravity.CENTER_VERTICAL);powerHead.addView(text("ACTIVE SOUND",11,ACCENT),new LinearLayout.LayoutParams(0,dp(28),1));powerText=text("OFF",29,TEXT);powerText.setTypeface(Typeface.create("sans-serif-light",0));revModeSwitch=toggle("REV 모드",state().optBoolean("revMode"),new Toggle(){public void change(boolean enabled){releaseRev();send("revMode",args("enabled",enabled));}});revModeSwitch.setTextSize(11);revModeSwitch.setSingleLine(true);revModeSwitch.setSwitchPadding(dp(7));revModeSwitch.setMinimumWidth(0);revModeSwitch.setMinHeight(dp(28));LinearLayout.LayoutParams rm=new LinearLayout.LayoutParams(dp(122),dp(32));rm.rightMargin=dp(12);powerHead.addView(revModeSwitch,rm);powerHead.addView(powerText);power.addView(powerHead);
        powerButton=button("사운드 켜기",true);powerButton.setTextSize(20);powerButton.setCompoundDrawablesWithIntrinsicBounds(new PowerGlyph(dp(22),BG),null,null,null);powerButton.setCompoundDrawablePadding(dp(8));powerButton.setOnClickListener(new View.OnClickListener(){public void onClick(View v){send("power",args("on",!(state().optBoolean("on")||state().optBoolean("loading")||state().optBoolean("revActive"))));}});LinearLayout.LayoutParams pb=new LinearLayout.LayoutParams(-1,dp(42));pb.topMargin=dp(6);power.addView(powerButton,pb);
        LinearLayout audition=row();
        revButton=button("REV",false);revButton.setTextColor(ACCENT);revButton.setContentDescription(ui("REV · 가속 60% · 자동 변속 · 길게 누르기"));revButton.setOnTouchListener(revTouch(false));
        brakeButton=button("REV Brake",false);brakeButton.setTextColor(ACCENT);brakeButton.setContentDescription(ui("REV Brake · 가상 감속 · 길게 누르기"));brakeButton.setOnTouchListener(revTouch(true));
        viewButton=button(model.optString("soundView","interior").equals("interior")?"실내음":"실외음",false);viewButton.setContentDescription(ui("실내음 / 실외음 전환"));viewButton.setOnClickListener(new View.OnClickListener(){public void onClick(View v){send("soundView",args("id",model.optString("soundView","interior").equals("interior")?"exterior":"interior"));}});
        shiftModeButton=button(model.optBoolean("eShift",true)?"e-Shift":"Direct EV",false);shiftModeButton.setTextColor(model.optBoolean("eShift",true)?ACCENT:TEXT);shiftModeButton.setContentDescription("Toggle 8-speed e-Shift or Direct EV pitch");shiftModeButton.setOnClickListener(new View.OnClickListener(){public void onClick(View v){send("eShift",args("enabled",!model.optBoolean("eShift",true)));}});
        evolutionButton=button("Evolution",false);evolutionButton.setTextColor(model.optBoolean("evolution",false)?ACCENT:TEXT);evolutionButton.setContentDescription("Toggle real-time Ioniq 5 N Evolution EV synthesizer");evolutionButton.setOnClickListener(new View.OnClickListener(){public void onClick(View v){send("evolution",args("enabled",!model.optBoolean("evolution",false)));}});
        for(Button b:new Button[]{revButton,brakeButton,viewButton,shiftModeButton,evolutionButton}){b.setTextSize(10);b.setSingleLine(true);b.setPadding(dp(2),0,dp(2),0);LinearLayout.LayoutParams cell=new LinearLayout.LayoutParams(0,-1,1);if(b!=revButton)cell.leftMargin=dp(4);audition.addView(b,cell);}LinearLayout.LayoutParams rv=new LinearLayout.LayoutParams(-1,dp(38));rv.topMargin=dp(6);power.addView(audition,rv);refreshRev(state());
        liveStatus=text("재생 준비",12,MUTED);statusSummary=liveStatus;liveStatus.setMaxLines(2);LinearLayout.LayoutParams sn=new LinearLayout.LayoutParams(-1,dp(30));sn.topMargin=dp(4);power.addView(liveStatus,sn);
        power.addView(new View(this),new LinearLayout.LayoutParams(1,0,1));LinearLayout volumeTitle=row();volumeTitle.addView(text("전체 음량",14,TEXT),new LinearLayout.LayoutParams(0,dp(25),1));masterReadout=text(Math.round(model.optDouble("master",PortController.DEFAULT_MASTER)*100)+"%",18,ACCENT);volumeTitle.addView(masterReadout);muteButton=button(model.optBoolean("muted")?"해제":"음소거",false);muteButton.setTextSize(10);muteButton.setPadding(0,0,0,0);muteButton.setOnClickListener(new View.OnClickListener(){public void onClick(View v){send("masterMute",null);}});LinearLayout.LayoutParams muteParams=new LinearLayout.LayoutParams(dp(55),dp(26));muteParams.leftMargin=dp(8);volumeTitle.addView(muteButton,muteParams);power.addView(volumeTitle);
        masterSlider=seek((int)Math.round(model.optDouble("master",PortController.DEFAULT_MASTER)*100),100,new Progress(){public void change(int v){send("master",args("value",v/100.0));}});power.addView(masterSlider,new LinearLayout.LayoutParams(-1,dp(36)));top.addView(power,new LinearLayout.LayoutParams(0,-1,.36f));body.addView(top,new LinearLayout.LayoutParams(-1,0,1));gap(body,12);
        LinearLayout telemetry=row();telemetry.setGravity(Gravity.CENTER_VERTICAL);telemetry.setPadding(dp(18),dp(8),dp(18),dp(8));telemetry.setBackground(shape(PANEL,12,0));liveRpm=metric(telemetry,"RPM","—",.16f);livePedal=metric(telemetry,"ACCELERATOR","—",.16f);liveSpeed=metric(telemetry,"차속 · km/h","—",.14f);liveBrake=metric(telemetry,"브레이크 · bar","—",.17f);liveGear=metric(telemetry,"GEAR","—",.12f);liveShift=metric(telemetry,"단수 변화","—",.17f);liveShift.setTextSize(17);trace=new RpmTrace(this);telemetry.addView(trace,new LinearLayout.LayoutParams(0,dp(48),.08f));body.addView(telemetry,new LinearLayout.LayoutParams(-1,dp(64)));return body;
    }
    private View channelsPage(){
        LinearLayout page=column();LinearLayout channels=row();
        for(final String role:new String[]{"engine","exhaust"}){
            final JSONObject c=object(model,role);LinearLayout card=panel();card.addView(section(role.equals("engine")?"ENGINE / 엔진음":"EXHAUST / 배기음",role));
            Switch channelToggle=toggle(array(c,"choices").length()>0?"채널 사용":"연결 음원 미지원",c.optBoolean("enabled",true),new Toggle(){public void change(boolean value){send("channel",args("channel",role,"enabled",value));}});channelToggle.setEnabled(array(c,"choices").length()>0&&string(c,"profileId").length()>0);card.addView(channelToggle);gap(card,8);
            card.addView(smallLabel("음원 선택"));card.addView(spinner(array(c,"choices"),string(c,"profileId"),new Choice(){public void choose(JSONObject item){send("channel",args("channel",role,"profileId",item.optString("id")),true);}}),new LinearLayout.LayoutParams(-1,dp(44)));gap(card,4);
            card.addView(slider("채널 음량",c.optDouble("volume",1),0,1,100,"%",new Value(){public void change(double value){send("channel",args("channel",role,"volume",value));}}));
            Button preview=button("▶  미리 듣기",false);preview.setEnabled(array(c,"choices").length()>0&&string(c,"profileId").length()>0);preview.setOnClickListener(new View.OnClickListener(){public void onClick(View v){send("preview",args("id",role));}});card.addView(new View(this),new LinearLayout.LayoutParams(1,0,1));gap(card,8);card.addView(preview,new LinearLayout.LayoutParams(-1,dp(40)));
            LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-1,1);if(role.equals("exhaust"))p.leftMargin=dp(16);channels.addView(card,p);
        }
        page.addView(channels,new LinearLayout.LayoutParams(-1,0,1));return page;
    }
    private View effectsPage(String[] ids){
        LinearLayout result=column();
        LinearLayout rail=row();
        for(int i=0;i<ids.length;i++){String id=ids[i];JSONObject effect=findEffect(id);View card=effectCard(id,effect);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-1,1);if(i<ids.length-1)p.rightMargin=dp(10);rail.addView(card,p);}
        result.addView(rail,new LinearLayout.LayoutParams(-1,0,1));return result;
    }
    private JSONObject findEffect(String id){JSONArray es=array(model,"effects");for(int i=0;i<es.length();i++){JSONObject e=es.optJSONObject(i);if(e!=null&&id.equals(e.optString("id")))return e;}return args("id",id,"label",effectName(id),"supported",false,"reason","이 차종에 연결된 음원이 없습니다.");}
    private View effectCard(final String id,final JSONObject e){
        LinearLayout card=panel();TextView index=text(effectTag(id),10,ACCENT);LinearLayout labelRow=row();labelRow.setGravity(Gravity.CENTER_VERTICAL);labelRow.addView(index,new LinearLayout.LayoutParams(0,dp(28),1));Button resetFx=button("초기화",false);resetFx.setTextSize(10);resetFx.setPadding(0,0,0,0);resetFx.setContentDescription(EnglishUi.effectReset(effectName(id),false));resetFx.setOnClickListener(new View.OnClickListener(){public void onClick(View v){message("효과 초기화",EnglishUi.effectReset(effectName(id),true),"초기화",new Runnable(){public void run(){send("effectReset",args("id",id),true);}});}});labelRow.addView(resetFx,new LinearLayout.LayoutParams(dp(52),dp(28)));card.addView(labelRow);TextView title=text(e.optString("label",effectName(id)),18,TEXT);title.setMaxLines(2);LinearLayout.LayoutParams tp=new LinearLayout.LayoutParams(-1,dp(50));tp.topMargin=dp(6);card.addView(title,tp);
        boolean supported=e.optBoolean("supported",false),hasSelection=string(e,"profileId").length()>0||string(e,"assetId").length()>0;Switch on=toggle(supported?(hasSelection?"사용":"음원을 선택하세요"):"미지원",e.optBoolean("enabled"),new Toggle(){public void change(boolean v){send("effect",args("id",id,"enabled",v));}});on.setEnabled(supported&&hasSelection);card.addView(on);gap(card,8);
        JSONArray choices=array(e,"choices");Choice choose=new Choice(){public void choose(JSONObject r){String kind=r.optString("kind");JSONObject a=args("id",id);try{if("stock".equals(kind)||"@stock".equals(r.optString("id")))a.put("autoStock",true);else{a.put("autoStock",false);a.put("profile".equals(kind)||"loop".equals(kind)?"profileId":"assetId",r.optString("id"));}}catch(Exception ignored){}send("effect",a,true);}};
        if(id.equals("ev")){JSONArray loops=new JSONArray(),shots=new JSONArray();for(int i=0;i<choices.length();i++){JSONObject r=choices.optJSONObject(i);if(r==null)continue;String kind=r.optString("kind");if(kind.equals("profile")||kind.equals("loop"))loops.put(r);else if(kind.equals("stock")){loops.put(r);shots.put(r);}else shots.put(r);}card.addView(smallLabel("보조 모터 · 감속음"));Spinner loop=spinner(loops,e.optBoolean("stockSelected",e.optBoolean("autoStock"))?"@stock":string(e,"profileId"),choose);loop.setEnabled(supported&&loops.length()>0);card.addView(loop,new LinearLayout.LayoutParams(-1,dp(42)));gap(card,6);card.addView(smallLabel("후진 효과음"));Spinner shot=spinner(shots,e.optBoolean("stockSelected",e.optBoolean("autoStock"))?"@stock":string(e,"assetId"),choose);shot.setEnabled(supported&&shots.length()>0);card.addView(shot,new LinearLayout.LayoutParams(-1,dp(42)));}
        else{String selected=e.optBoolean("stockSelected",e.optBoolean("autoStock"))?"@stock":string(e,"profileId");if(selected.length()==0)selected=string(e,"assetId");Spinner sound=spinner(choices,selected,choose);sound.setEnabled(supported);card.addView(sound,new LinearLayout.LayoutParams(-1,dp(42)));}
        View volume=slider("음량",e.optDouble("volume",.25),0,1,1000,"%",new Value(){public void change(double v){send("effect",args("id",id,"volume",v));}});enableChildren(volume,supported);card.addView(volume);
        View intensity=slider(id.equals("turbo")||id.equals("supercharger")||id.equals("transmission")?"회전음 강도":"강도",e.optDouble("intensity",.6),0,1,100,"%",new Value(){public void change(double v){send("effect",args("id",id,"intensity",v));}});enableChildren(intensity,supported);card.addView(intensity);if(id.equals("turbo")||id.equals("transmission")){TextView responseNote=text(id.equals("turbo")?"RPM·페달 기반 부스트 연출":"엔진 RPM 기반 회전수 연출",10,MUTED);responseNote.setMaxLines(2);card.addView(responseNote);}
        if(id.equals("pops")||id.equals("antilag")){View frequency=slider("평균 발생 밀도",e.optDouble("frequency",3),.2,12,118,"회/초",new Value(){public void change(double v){send("effect",args("id",id,"frequency",v));}});enableChildren(frequency,supported);card.addView(frequency);}
        if(id.equals("pops")){View length=slider("최대 버스트 길이",e.optDouble("length",1),.04,3,296,"초",new Value(){public void change(double v){send("effect",args("id",id,"length",v));}});enableChildren(length,supported);card.addView(length);}
        if(!id.equals("turbo")&&!id.equals("transmission")&&!id.equals("supercharger")){double length=e.isNull("sampleLength")?e.optDouble("sampleDuration",1):e.optDouble("sampleLength",1),maximum=Math.min(180,Math.max(.04,Math.max(length,e.optDouble("sampleDuration",length))));View trim=slider("음원 재생 길이",length,.001,maximum,Math.max(1,(int)Math.round((maximum-.001)*1000)),"초",new Value(){public void change(double v){send("effect",args("id",id,"sampleLength",v));}});enableChildren(trim,supported&&string(e,"assetId").length()>0);card.addView(trim);}
        Button listen=button(id.equals("ev")?"▶  후진음 듣기":"▶  선택 음원 듣기",false);listen.setEnabled(supported&&hasSelection&&(!id.equals("ev")||string(e,"assetId").length()>0));listen.setAlpha(listen.isEnabled()?1:.35f);listen.setOnClickListener(new View.OnClickListener(){public void onClick(View v){send("preview",args("id",id,"kind",id.equals("ev")?"shot":"default"));}});gap(card,9);card.addView(listen,new LinearLayout.LayoutParams(-1,dp(42)));if(id.equals("ev")){Button loop=button("▶  모터음 듣기",false);loop.setEnabled(string(e,"profileId").length()>0);loop.setOnClickListener(new View.OnClickListener(){public void onClick(View v){send("preview",args("id","ev","kind","loop"));}});gap(card,6);card.addView(loop,new LinearLayout.LayoutParams(-1,dp(42)));}gap(card,9);
        return scroll(card);
    }
    private Button headerPower,viewButton,shiftModeButton,evolutionButton,revButton,brakeButton;private Switch revModeSwitch,autoStartSwitch;
    private View bottomActions(){LinearLayout line=row();line.setGravity(Gravity.CENTER_VERTICAL);Button off=headerPower=button(state().optBoolean("on")?"사운드 끄기":"사운드 켜기",true);off.setOnClickListener(new View.OnClickListener(){public void onClick(View v){send("power",args("on",!(state().optBoolean("on")||state().optBoolean("loading")||state().optBoolean("revActive"))));}});LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(dp(104),dp(38));p.leftMargin=dp(8);line.addView(off,p);Button reset=button("현재 프로필 초기화",false);reset.setOnClickListener(new View.OnClickListener(){public void onClick(View v){message("프로필 초기화","이 차종의 선택한 프로필만 Stock 설정으로 돌아갑니다.","초기화",new Runnable(){public void run(){send("reset",null,true);}});}});LinearLayout.LayoutParams r=new LinearLayout.LayoutParams(dp(112),dp(38));r.leftMargin=dp(8);line.addView(reset,r);line.setPadding(0,0,dp(12),0);for(int i=0;i<line.getChildCount();i++){Button b=(Button)line.getChildAt(i);b.setTextSize(11);b.setPadding(dp(6),0,dp(6),0);}return line;}

    private void showBrands(){readModel();screenMode=1;brandId="";showSelector("차량 선택","",array(model,"brands"),true);}
    private void showVehicles(String brand){brandId=brand;screenMode=2;JSONArray filtered=new JSONArray(),vs=array(model,"vehicles");for(int i=0;i<vs.length();i++){JSONObject v=vs.optJSONObject(i);if(v!=null&&brand.equals(v.optString("brandId",v.optString("manufacturer"))))filtered.put(v);}showSelector(brand,"",filtered,false);}
    private void showSelector(String title,String subtitle,final JSONArray items,final boolean brands){
        screenGeneration++;imageLoader.beginScreen();screen.removeAllViews();LinearLayout layout=column();layout.setPadding(0,dp(12),0,dp(14));screen.addView(layout,fill());
        LinearLayout head=row();head.setPadding(dp(16),0,dp(16),0);head.setGravity(Gravity.CENTER_VERTICAL);Button back=button("‹  뒤로",false);back.setOnClickListener(new View.OnClickListener(){public void onClick(View v){onBackPressed();}});head.addView(studioWordmark(),new LinearLayout.LayoutParams(0,dp(44),1));TextView text=text(title,23,TEXT);text.setPadding(dp(18),0,dp(20),0);head.addView(text);TextView count=text(EnglishUi.count(items.length(),brands),12,ACCENT);head.addView(count);LinearLayout.LayoutParams backParams=new LinearLayout.LayoutParams(dp(100),dp(42));backParams.leftMargin=dp(24);head.addView(back,backParams);layout.addView(head);gap(layout,8);
        LinearLayout sub=row();sub.setGravity(Gravity.CENTER_VERTICAL);sub.addView(text(subtitle,14,MUTED),new LinearLayout.LayoutParams(0,dp(40),1));final EditText search=new EditText(this);search.setTextSize(14);search.setTextColor(TEXT);search.setHintTextColor(MUTED);search.setSingleLine(true);search.setHint(ui(brands?"브랜드 검색":"차량 검색"));search.setPadding(dp(14),0,dp(14),0);search.setBackground(shape(PANEL,8,BORDER));sub.addView(search,new LinearLayout.LayoutParams(dp(230),dp(38)));layout.addView(sub);gap(layout,18);
        final SelectorRail rail=new SelectorRail(items,brands);layout.addView(rail,new LinearLayout.LayoutParams(-1,0,1));
        final int filterGeneration=screenGeneration;final Runnable filter=new Runnable(){public void run(){if(screenGeneration==filterGeneration)rail.filter(search.getText().toString());}};
        search.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int st,int c,int a){}public void onTextChanged(CharSequence s,int st,int before,int count){handler.removeCallbacks(filter);handler.postDelayed(filter,150);}public void afterTextChanged(Editable e){}});
        gap(layout,14);LinearLayout foot=row();foot.addView(new View(this),new LinearLayout.LayoutParams(0,dp(28),1));TextView mark=text(brands?"01  /  BRAND":"02  /  VEHICLE",11,ACCENT);foot.addView(mark);layout.addView(foot);
    }
    private View selectionCard(final JSONObject item,final boolean brand){
        LinearLayout card=column();card.setPadding(dp(14),dp(18),dp(14),dp(16));card.setBackground(buttonState(CARD,0xff303030));card.setClickable(true);card.setFocusable(true);
        TextView top=text(brand?"SOUND COLLECTION":String.valueOf(item.optInt("year",0)),brand?10:17,brand?MUTED:ACCENT);if(top.getText().equals("0"))top.setText("SOUND PROFILE");card.addView(top);gap(card,8);
        FrameLayout picture=new FrameLayout(this);ImageView image=brand?new ImageView(this):new RoundedPhoto(this);image.setScaleType(brand?ImageView.ScaleType.FIT_CENTER:ImageView.ScaleType.CENTER_CROP);int pad=brand?dp(18):0;image.setPadding(pad,pad,pad,pad);if(brand){View plaque=new View(this);plaque.setBackground(shape(item.optBoolean("logoDark")?0xff172029:0xffe4e7e9,12,0));FrameLayout.LayoutParams plaqueParams=new FrameLayout.LayoutParams(-1,-1);plaqueParams.setMargins(dp(8),dp(10),dp(8),dp(10));picture.addView(plaque,plaqueParams);}picture.addView(image,fill());String path=item.optString(brand?"logo":"photo");
        if(path.length()==0||!item.optBoolean("imageAvailable",true)){TextView placeholder=text(brand?item.optString("id"):"이미지 준비 중",brand?22:12,MUTED);placeholder.setGravity(Gravity.CENTER);picture.addView(placeholder,fill());}else imageLoader.bind(image,path,360,260);
        card.addView(picture,new LinearLayout.LayoutParams(-1,0,1));gap(card,12);
        TextView name=text(brand?item.optString("name",item.optString("id")):item.optString("name",item.optString("displayName")),brand?22:19,TEXT);name.setTypeface(Typeface.create("sans-serif-medium",0));name.setMaxLines(brand?3:2);name.setEllipsize(android.text.TextUtils.TruncateAt.END);name.setGravity(Gravity.LEFT|Gravity.BOTTOM);card.addView(name,new LinearLayout.LayoutParams(-1,dp(brand?74:48)));
        LinearLayout lower=row();TextView detail=text(brand?EnglishUi.count(item.optInt("vehicleCount"),false):item.optString("vehicleSpec",item.optString("engineSpec","엔진 · 과급기 · 배기량 미확인")),brand?10:13,brand?MUTED:TEXT);detail.setMaxLines(3);detail.setLineSpacing(dp(3),1);lower.addView(detail,new LinearLayout.LayoutParams(0,dp(brand?34:72),1));card.addView(lower);card.setContentDescription(name.getText()+ui(", 선택"));return card;
    }

    private void refreshLive(){if(controller==null||binding)return;readModel();refreshStorage();refreshDialogs();refreshPresets();if(screenMode!=0)return;if(pendingRevision>=0&&model.optLong("commandRevision",0)>=pendingRevision){pendingRevision=-1;refreshPages();return;}if(!lastKey.equals(structuralKey())){refreshPages();return;}JSONObject s=state();boolean on=s.optBoolean("on"),loading=s.optBoolean("loading");if(headerPower!=null)updateText(headerPower,on||loading?"사운드 끄기":"사운드 켜기");if(viewButton!=null)updateText(viewButton,model.optString("soundView","interior").equals("interior")?"실내음":"실외음");if(shiftModeButton!=null){boolean es=model.optBoolean("eShift",true);updateText(shiftModeButton,es?"e-Shift":"Direct EV");shiftModeButton.setTextColor(es?ACCENT:TEXT);}if(evolutionButton!=null){boolean ev=model.optBoolean("evolution",false);evolutionButton.setTextColor(ev?ACCENT:TEXT);}if(autoStartSwitch!=null){boolean auto=model.optBoolean("autoStart",true);if(autoStartSwitch.isChecked()!=auto){boolean was=binding;binding=true;autoStartSwitch.setChecked(auto);binding=was;}}refreshRev(s);if(powerText!=null){updateText(powerText,s.optBoolean("revActive")?"REV":loading?"PREPARING":on?"ON":"OFF");powerText.setTextColor(on?ACCENT:TEXT);}if(powerButton!=null){updateText(powerButton,on||loading||s.optBoolean("revActive")?"사운드 끄기":audioReady()?"사운드 켜기":"음원 연결하기");powerButton.setContentDescription(ui(on||loading||s.optBoolean("revActive")?"액티브 사운드 끄기":audioReady()?"액티브 사운드 켜기":"음원 저장소 연결 안내"));}if(liveStatus!=null)updateText(liveStatus,ui(s.optBoolean("revActive")?"REV · 가상 입력 · ":s.optString("inputMode","vehicle").equals("vehicle")&&string(s,"preview").length()==0?"차량 신호 · ":"가상 입력 · ")+ui(s.optString("status",on?"재생 중":"꺼짐")));if(muteButton!=null)updateText(muteButton,model.optBoolean("muted")?"해제":"음소거");int volume=(int)Math.round(model.optDouble("master",PortController.DEFAULT_MASTER)*100);if(masterReadout!=null)updateText(masterReadout,volume+"%");if(masterSlider!=null&&!masterSlider.isPressed()&&masterSlider.getProgress()!=volume){binding=true;masterSlider.setProgress(volume);binding=false;}boolean awaiting="vehicle".equals(s.optString("source"))&&!s.optBoolean("ready");double r=awaiting?Double.NaN:s.optDouble("rpm",Double.NaN),p=awaiting?Double.NaN:s.optDouble("pedal",Double.NaN);if(liveRpm!=null)updateText(liveRpm,Double.isNaN(r)?"—":String.format(Locale.US,"%,d",Math.round(r)));if(livePedal!=null)updateText(livePedal,Double.isNaN(p)?"—":Math.round(p*100)+"%");int g=s.optInt("gear",0);if(liveGear!=null){updateText(liveGear,s.optString("gearLabel",g<0?"R":g==0?"N":String.valueOf(g)));liveGear.setTextSize(liveGear.getText().length()>3?13:27);}if(liveSpeed!=null)updateText(liveSpeed,s.isNull("speedKph")?"—":String.format(Locale.US,"%.0f",s.optDouble("speedKph")));if(liveBrake!=null)updateText(liveBrake,s.isNull("brakePressureBar")?"—":String.format(Locale.US,"%.1f",s.optDouble("brakePressureBar")));if(liveShift!=null)updateText(liveShift,s.optString("gearChangeLabel","미수신"));if(trace!=null)trace.setRpm(r,on);}

    private void showStorage(){
        readModel();if(storageDialog!=null&&storageDialog.isShowing()){refreshStorage();return;}
        LinearLayout content=column();content.setPadding(dp(24),dp(20),dp(24),dp(20));content.addView(text("음원 저장소",23,TEXT));gap(content,12);
        storageStatus=text("음원 확인 중",16,ACCENT);content.addView(storageStatus);gap(content,6);storageDetail=text("",12,MUTED);content.addView(storageDetail);gap(content,16);
        content.addView(smallLabel("음원 위치"));storageChoices=column();content.addView(storageChoices,new LinearLayout.LayoutParams(-1,dp(46)));gap(content,10);
        content.addView(text("앱 설치 공간에 복사하지 않고 선택한 위치에서 음원을 읽습니다. 저장소를 바꾸면 재생이 멈추며, 확인 후 직접 켜주세요.",12,MUTED));gap(content,18);
        JSONObject compatibility=object(model,"compatibility");String support=compatibility.optString("supportState","");
        TextView supported=text(support.equals("REFERENCE_PROFILE")?"차량 연결 프로필 확인됨":support.equals("NEEDS_MAPPING")?"차량 연결 프로필 준비 중":"차량 호환 정보",12,ACCENT);content.addView(supported);gap(content,8);
        Button report=button("차량 호환 정보 저장",false);report.setOnClickListener(new View.OnClickListener(){public void onClick(View v){pendingCompatibilityNotice=model.optLong("noticeId",0);send("compatibilityExport",null);}});content.addView(report,new LinearLayout.LayoutParams(-1,dp(40)));gap(content,12);
        LinearLayout actions=row();storageRetry=button("음원 다시 확인",true);storageRetry.setOnClickListener(new View.OnClickListener(){public void onClick(View v){send("storageCheck",null);}});actions.addView(storageRetry,new LinearLayout.LayoutParams(0,dp(44),1));Button close=button("닫기",false);close.setOnClickListener(new View.OnClickListener(){public void onClick(View v){if(storageDialog!=null)storageDialog.dismiss();}});LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(dp(110),dp(44));cp.leftMargin=dp(12);actions.addView(close,cp);content.addView(actions);
        storageChoicesKey="";storageDialog=new android.app.Dialog(this);storageDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);FrameLayout frame=new FrameLayout(this);frame.setBackground(shape(PANEL,18,BORDER));frame.setPadding(dp(1),dp(1),dp(1),dp(1));frame.addView(scroll(content),new FrameLayout.LayoutParams(-1,-2));storageDialog.setContentView(frame);storageDialog.setOnDismissListener(new DialogInterface.OnDismissListener(){public void onDismiss(DialogInterface d){storageDialog=null;storageStatus=null;storageDetail=null;storageChoices=null;storageSelector=null;storageRetry=null;}});storageDialog.show();Window w=storageDialog.getWindow();if(w!=null){w.setBackgroundDrawableResource(android.R.color.transparent);w.setLayout(Math.min(dp(680),getResources().getDisplayMetrics().widthPixels-dp(40)),WindowManager.LayoutParams.WRAP_CONTENT);}refreshStorage();
    }
    private void refreshStorage(){
        JSONObject storage=object(model,"storage");boolean ready=storage.optBoolean("ready"),checking=storage.optBoolean("checking");String status=storage.optString("status",checking?"음원 확인 중":"음원팩을 연결해 주세요");
        if(storageButton!=null){updateText(storageButton,checking?"저장소 확인 중":"음원 저장소");storageButton.setContentDescription(ui("음원 저장소: ")+ui(status));}
        if(storageDialog==null||!storageDialog.isShowing())return;
        if(storageStatus!=null){updateText(storageStatus,status);storageStatus.setTextColor(ready?ACCENT:TEXT);}
        String detail=ui(storage.optString("detail","음원이 없어도 차량 선택과 사운드 설정은 사용할 수 있습니다."));long total=storage.optLong("totalBytes"),done=storage.optLong("progressBytes");if(checking&&total>0)detail+=(detail.length()>0?"\n":"")+ui("확인 중  ")+Math.min(100,Math.round(done*100.0/total))+"%";
        if(storageDetail!=null)updateText(storageDetail,detail);if(storageRetry!=null){storageRetry.setEnabled(!checking);updateText(storageRetry,checking?"음원 확인 중…":"음원 다시 확인");storageRetry.setAlpha(checking?.5f:1);}
        JSONArray choices=array(storage,"choices");String key=storage.optString("selectedId","auto")+"/"+choices.toString();if(storageChoices!=null&&!key.equals(storageChoicesKey)){
            storageChoicesKey=key;storageChoices.removeAllViews();JSONArray display=new JSONArray();for(int i=0;i<choices.length();i++){JSONObject item=choices.optJSONObject(i);if(item!=null)display.put(args("id",item.optString("id"),"label",ui(item.optString("label",item.optString("id")))+(item.optBoolean("available")?"":ui(" · 확인 필요"))));}
            storageSelector=spinner(display,storage.optString("selectedId","auto"),new Choice(){public void choose(JSONObject item){send("storageSelect",args("id",item.optString("id")));}});storageChoices.addView(storageSelector,new LinearLayout.LayoutParams(-1,-1));
        }
        if(storageSelector!=null)storageSelector.setEnabled(!checking&&choices.length()>0);
    }

    private View buildPresets(){presetStyle=-1;LinearLayout bar=row();bar.setGravity(Gravity.CENTER_VERTICAL);bar.setPadding(dp(16),0,dp(16),0);bar.addView(text("PRESET",11,ACCENT),new LinearLayout.LayoutParams(dp(66),-2));selectedPreset=model.optInt("presetNumber",1);for(int i=0;i<StudioPresets.COUNT;i++){final int number=i+1;Button button=button(String.format(Locale.US,"%02d",number),number==selectedPreset);button.setTextSize(13);button.setOnClickListener(new View.OnClickListener(){public void onClick(View v){releaseRev();selectedPreset=number;send("presetSelect",args("number",number),true);}});presetButtons[i]=button;LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(56),dp(34));lp.rightMargin=dp(6);bar.addView(button,lp);}Button save=button("프리셋 저장",false);save.setOnClickListener(new View.OnClickListener(){public void onClick(View v){pendingSaveNotice=model.optLong("noticeId",0);send("presetSave",args("number",selectedPreset));}});bar.addView(save,new LinearLayout.LayoutParams(dp(126),dp(34)));bar.addView(new View(this),new LinearLayout.LayoutParams(0,1,1));autoStartSwitch=toggle("자동 시작",model.optBoolean("autoStart",true),new Toggle(){public void change(boolean enabled){send("autoStart",args("enabled",enabled));}});autoStartSwitch.setTextSize(12);autoStartSwitch.setSingleLine(true);autoStartSwitch.setSwitchPadding(dp(8));autoStartSwitch.setMinimumWidth(0);autoStartSwitch.setContentDescription("Toggle automatic active sound playback on head unit startup");bar.addView(autoStartSwitch,new LinearLayout.LayoutParams(-2,dp(38)));return bar;}
    private void refreshPresets(){selectedPreset=model.optInt("presetNumber",selectedPreset);JSONArray entries=array(model,"presets");int style=selectedPreset;for(int i=0;i<entries.length();i++)if(entries.optJSONObject(i)!=null&&entries.optJSONObject(i).optBoolean("saved"))style|=1<<(i+4);if(style==presetStyle)return;presetStyle=style;for(int i=0;i<StudioPresets.COUNT;i++)if(presetButtons[i]!=null){boolean saved=i<entries.length()&&entries.optJSONObject(i).optBoolean("saved");String label=String.format(Locale.US,"%02d",i+1)+(saved?"  •":"");updateText(presetButtons[i],label);presetButtons[i].setTextColor(i+1==selectedPreset?BG:TEXT);presetButtons[i].setBackground(buttonState(i+1==selectedPreset?ACCENT:CARD,0xffd4e4f3));}}
    private android.app.Dialog themed(View content,int width){android.app.Dialog d=new android.app.Dialog(this);d.requestWindowFeature(Window.FEATURE_NO_TITLE);d.setContentView(content);d.show();Window w=d.getWindow();if(w!=null){w.setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,WindowManager.LayoutParams.FLAG_FULLSCREEN);w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);w.setBackgroundDrawableResource(android.R.color.transparent);w.setLayout(Math.min(dp(width),getResources().getDisplayMetrics().widthPixels-dp(40)),-2);}return d;}
    private void message(String title,String description,String positive,final Runnable action){if(destroyed||isFinishing())return;if(messageDialog!=null)messageDialog.dismiss();LinearLayout body=panel();body.addView(section(title,""));TextView copy=text(description,16,TEXT);copy.setPadding(0,dp(10),0,dp(20));body.addView(copy);LinearLayout buttons=row();if(action!=null){Button cancel=button("취소",false);cancel.setOnClickListener(new View.OnClickListener(){public void onClick(View v){messageDialog.dismiss();}});LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(0,dp(44),1);cp.rightMargin=dp(10);buttons.addView(cancel,cp);}Button ok=button(positive,true);ok.setOnClickListener(new View.OnClickListener(){public void onClick(View v){messageDialog.dismiss();if(action!=null)action.run();}});buttons.addView(ok,new LinearLayout.LayoutParams(0,dp(44),1));body.addView(buttons);messageDialog=themed(body,480);}
    private void showLoading(){if(loadingDialog!=null||destroyed||isFinishing()||revHeld)return;LinearLayout box=panel();box.addView(section("사운드 준비 중",""));box.addView(text("선택한 음원과 설정을 불러오고 있습니다.",15,TEXT));gap(box,18);android.widget.ProgressBar progress=new android.widget.ProgressBar(this);progress.getIndeterminateDrawable().setColorFilter(ACCENT,android.graphics.PorterDuff.Mode.SRC_IN);box.addView(progress,new LinearLayout.LayoutParams(-1,dp(32)));gap(box,16);Button cancel=button("취소",false);cancel.setOnClickListener(new View.OnClickListener(){public void onClick(View v){loadingRevision=-1;send("stopPreview",null);if(loadingDialog!=null){loadingDialog.dismiss();loadingDialog=null;}}});box.addView(cancel,new LinearLayout.LayoutParams(-1,dp(40)));loadingDialog=themed(box,440);loadingDialog.setCancelable(false);}
    private void refreshDialogs(){if(pendingCompatibilityNotice>=0&&model.optLong("noticeId",0)>pendingCompatibilityNotice){pendingCompatibilityNotice=-1;message("차량 호환 정보",model.optString("noticeText"),"확인",null);}boolean loading=state().optBoolean("loading")||loadingRevision>=0&&model.optLong("commandRevision",0)<loadingRevision;if(loading&&!revHeld)showLoading();else if(!loading){loadingRevision=-1;if(loadingDialog!=null){loadingDialog.dismiss();loadingDialog=null;}}if(pendingSaveNotice>=0&&model.optLong("noticeId",0)>pendingSaveNotice){pendingSaveNotice=-1;message("프리셋 저장 완료",model.optString("noticeText"),"확인",null);}String status=state().optString("status");if((status.startsWith("처리 실패")||status.startsWith("음원 준비 실패")||status.startsWith("출력 오류"))&&!status.equals(lastError)){lastError=status;pendingCompatibilityNotice=-1;message("설정 확인",status,"확인",null);}}
    private String lastError="";
    private final class RoundedPhoto extends ImageView {final android.graphics.Path clip=new android.graphics.Path();final RectF bounds=new RectF();RoundedPhoto(Context c){super(c);}protected void onSizeChanged(int w,int h,int oldW,int oldH){super.onSizeChanged(w,h,oldW,oldH);bounds.set(0,0,w,h);clip.reset();clip.addRoundRect(bounds,dp(12),dp(12),android.graphics.Path.Direction.CW);}protected void onDraw(Canvas c){int save=c.save();c.clipPath(clip);super.onDraw(c);c.restoreToCount(save);}}

    private TextView metric(LinearLayout row,String label,String value,float weight){LinearLayout box=column();box.addView(text(label,10,MUTED));TextView number=text(value,27,TEXT);number.setTypeface(Typeface.create("sans-serif-light",0));box.addView(number);row.addView(box,new LinearLayout.LayoutParams(0,-2,weight));return number;}
    private View pageTitle(String title,String subtitle){LinearLayout p=column();p.setPadding(dp(2),0,0,dp(12));TextView t=text(title,24,TEXT);t.setTypeface(Typeface.create("sans-serif-light",0));p.addView(t);if(subtitle.length()>0){gap(p,5);p.addView(text(subtitle,12,MUTED));}return p;}
    private TextView section(String value,String unused){TextView t=text(value,20,ACCENT);t.setPadding(0,0,0,dp(10));return t;}
    private interface Choice{void choose(JSONObject item);}private interface Toggle{void change(boolean value);}private interface Progress{void change(int value);}private interface Value{void change(double value);}
    private Spinner spinner(final JSONArray items,String selected,final Choice listener){
        final Spinner spinner=new Spinner(this);
        final JSONArray rows=new JSONArray();
        boolean found=false;
        for(int i=0;i<items.length();i++){JSONObject r=items.optJSONObject(i);if(r!=null&&selected.equals(string(r,"id")))found=true;}
        if(!found&&items.length()>0)rows.put(args("id","","label",selected.length()==0?"선택 안 함 · 음원 선택":"저장된 음원 미확인"));
        for(int i=0;i<items.length();i++)if(items.optJSONObject(i)!=null)rows.put(items.optJSONObject(i));
        int position=0;for(int i=0;i<rows.length();i++)if(selected.equals(string(rows.optJSONObject(i),"id")))position=i;
        android.widget.BaseAdapter adapter=new android.widget.BaseAdapter(){
            final android.util.SparseArray<String> labels=new android.util.SparseArray<String>();
            public int getCount(){return Math.max(1,rows.length());}public long getItemId(int p){return p;}
            public Object getItem(int p){String label=labels.get(p);if(label==null){JSONObject r=rows.optJSONObject(p);label=r==null?"연결된 음원 없음":r.optString("label",r.optString("displayName",r.optString("name",EnglishUi.number(p+1))));if(r!=null)label=ConfigurationOrder.label(r.optString("id"),label.replace("원형","기본"));label=ui(label);labels.put(p,label);}return label;}
            public View getView(int p,View convert,ViewGroup parent){TextView v=convert instanceof TextView?(TextView)convert:new TextView(StudioActivity.this);v.setText((String)getItem(p));v.setTextColor(TEXT);v.setTextSize(14);v.setGravity(Gravity.CENTER_VERTICAL);v.setSingleLine(true);v.setEllipsize(android.text.TextUtils.TruncateAt.END);v.setPadding(dp(12),0,dp(20),0);return v;}
            public View getDropDownView(int p,View convert,ViewGroup parent){TextView v=(TextView)getView(p,convert,parent);v.setTextSize(15);v.setPadding(dp(18),dp(12),dp(18),dp(12));v.setMinHeight(dp(48));v.setBackgroundColor(PANEL);return v;}
        };
        spinner.setAdapter(adapter);spinner.setBackground(shape(CARD,8,BORDER));spinner.setSelection(position,false);
        final int[] previous={position};
        spinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){public void onNothingSelected(android.widget.AdapterView<?> a){}public void onItemSelected(android.widget.AdapterView<?> a,View view,int pos,long id){if(pos==previous[0])return;previous[0]=pos;if(!binding&&pos<rows.length()&&string(rows.optJSONObject(pos),"id").length()>0)listener.choose(rows.optJSONObject(pos));}});
        return spinner;
    }
    private Switch toggle(String label,boolean value,final Toggle listener){Switch s=new StudioToggle(this);s.setText(ui(label));s.setTextColor(TEXT);s.setTextSize(14);s.setPadding(0,dp(3),0,dp(3));s.setMinHeight(dp(38));s.setChecked(value);s.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener(){public void onCheckedChanged(CompoundButton b,boolean v){if(!binding)listener.change(v);}});return s;}
    private View slider(String label,double value,final double min,final double max,final int steps,final String unit,final Value listener){LinearLayout l=column();l.setPadding(0,dp(9),0,0);LinearLayout header=row();header.addView(text(label,12,MUTED),new LinearLayout.LayoutParams(0,dp(22),1));final TextView output=text(format(value,unit),13,ACCENT);output.setGravity(Gravity.CENTER);output.setPadding(dp(8),dp(2),dp(8),dp(2));output.setBackground(shape(0xff202e39,6,0xff354e5c));header.addView(output);l.addView(header);SeekBar b=seek((int)Math.round((value-min)/(max-min)*steps),steps,new Progress(){public void change(int n){double v=min+(max-min)*n/steps;output.setText(format(v,unit));listener.change(v);}});l.addView(b,new LinearLayout.LayoutParams(-1,dp(34)));return l;}
    private String format(double v,String unit){if(unit.equals("%"))return Math.abs(v*100-Math.round(v*100))<.001?Math.round(v*100)+"%":String.format(Locale.US,"%.1f%%",v*100);if(unit.equals("RPM"))return String.valueOf(Math.round(v));return String.format(Locale.US,unit.equals("초")?"%.3f %s":"%.1f %s",v,ui(unit));}
    private SeekBar seek(int value,int max,final Progress listener){SeekBar s=new StudioSlider(this);s.setMax(max);s.setProgress(Math.max(0,Math.min(max,value)));s.setPadding(dp(12),0,dp(12),0);s.setOnTouchListener(new View.OnTouchListener(){public boolean onTouch(View v,MotionEvent e){int action=e.getActionMasked();if(action==MotionEvent.ACTION_DOWN)v.getParent().requestDisallowInterceptTouchEvent(true);else if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL)v.getParent().requestDisallowInterceptTouchEvent(false);return false;}});s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onStartTrackingTouch(SeekBar b){b.getParent().requestDisallowInterceptTouchEvent(true);}public void onStopTrackingTouch(SeekBar b){b.getParent().requestDisallowInterceptTouchEvent(false);}public void onProgressChanged(SeekBar b,int v,boolean user){if(user&&!binding)listener.change(v);}});return s;}
    private void enableChildren(View v,boolean enabled){v.setEnabled(enabled);v.setAlpha(enabled?1:.4f);if(v instanceof ViewGroup)for(int i=0;i<((ViewGroup)v).getChildCount();i++)enableChildren(((ViewGroup)v).getChildAt(i),enabled);}
    private void loadImage(final ImageView image,final String path){imageLoader.bind(image,path,path!=null&&path.contains("branding/")?120:900,path!=null&&path.contains("branding/")?60:600);}
    private void releaseCard(View view){if(view instanceof ImageView){view.setTag(null);((ImageView)view).setImageDrawable(null);}if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++)releaseCard(group.getChildAt(i));}}
    /** Continuous horizontal movement with only the visible cards and one neighbour retained. */
    private final class SelectorRail extends HorizontalScrollView {
        final int generation=screenGeneration;final JSONArray source;final boolean brands;final FrameLayout content;final java.util.ArrayList<JSONObject> shown=new java.util.ArrayList<JSONObject>();final java.util.LinkedHashMap<Integer,View> mounted=new java.util.LinkedHashMap<Integer,View>();final int cardWidth,stride;
        SelectorRail(JSONArray items,boolean brand){super(StudioActivity.this);source=items;brands=brand;cardWidth=Math.max(dp(172),(getResources().getDisplayMetrics().widthPixels-dp(100))/5);stride=cardWidth+dp(14);setHorizontalScrollBarEnabled(false);setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);content=new FrameLayout(StudioActivity.this);addView(content,new HorizontalScrollView.LayoutParams(1,-1));filter("");}
        void filter(String text){for(View view:mounted.values())releaseCard(view);mounted.clear();content.removeAllViews();shown.clear();String query=text.toLowerCase(Locale.ROOT);for(int i=0;i<source.length();i++){JSONObject item=source.optJSONObject(i);if(item==null)continue;String label=brands?item.optString("name",item.optString("id")):item.optString("name",item.optString("displayName"));if(label.toLowerCase(Locale.ROOT).contains(query)||item.optString("displayName").toLowerCase(Locale.ROOT).contains(query))shown.add(item);}content.setMinimumWidth(Math.max(1,shown.size()*stride-dp(14)));content.setLayoutParams(new HorizontalScrollView.LayoutParams(Math.max(1,shown.size()*stride-dp(14)),-1));scrollTo(0,0);updateCards();}
        void updateCards(){if(generation!=screenGeneration)return;int viewport=getWidth()>0?getWidth():getResources().getDisplayMetrics().widthPixels-dp(52);int first=Math.max(0,getScrollX()/stride-1),last=Math.min(shown.size()-1,(getScrollX()+viewport)/stride+1);java.util.Iterator<java.util.Map.Entry<Integer,View>> it=mounted.entrySet().iterator();while(it.hasNext()){java.util.Map.Entry<Integer,View> entry=it.next();if(entry.getKey()<first||entry.getKey()>last){releaseCard(entry.getValue());content.removeView(entry.getValue());it.remove();}}
            for(int i=first;i<=last;i++){if(mounted.containsKey(i))continue;final JSONObject item=shown.get(i);View card=selectionCard(item,brands);FrameLayout.LayoutParams params=new FrameLayout.LayoutParams(cardWidth,-1);params.leftMargin=i*stride;content.addView(card,params);mounted.put(i,card);card.setOnClickListener(new View.OnClickListener(){public void onClick(View v){if(brands)showVehicles(item.optString("id"));else{send("car",args("id",item.optString("id",item.optString("carId"))));page=0;screenMode=0;buildStudio();}}});}
        }
        @Override protected void onScrollChanged(int x,int y,int oldX,int oldY){super.onScrollChanged(x,y,oldX,oldY);if(content!=null)updateCards();}
        @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){super.onSizeChanged(w,h,oldW,oldH);post(new Runnable(){public void run(){updateCards();}});}
    }
    private static String string(JSONObject o,String key){return o==null||o.isNull(key)?"":o.optString(key,"");}
    private static JSONObject object(JSONObject root,String key){JSONObject o=root.optJSONObject(key);return o==null?new JSONObject():o;}
    private static JSONArray array(JSONObject root,String key){JSONArray a=root.optJSONArray(key);if(a==null&&root.optJSONObject("catalog")!=null)a=root.optJSONObject("catalog").optJSONArray(key);return a==null?new JSONArray():a;}
    private LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.HORIZONTAL);return l;}private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout panel(){LinearLayout l=column();l.setPadding(dp(18),dp(15),dp(18),dp(15));l.setBackground(shape(PANEL,14,BORDER));return l;}
    private ScrollView scroll(View child){ScrollView s=new ScrollView(this);s.setFillViewport(true);s.setVerticalScrollBarEnabled(false);s.addView(child,new ScrollView.LayoutParams(-1,-2));return s;}
    private void updateText(TextView view,String value){String shown=ui(value);if(!android.text.TextUtils.equals(view.getText(),shown))view.setText(shown);}
    private TextView text(String s,int size,int color){TextView v=new TextView(this);v.setText(ui(s));v.setTextColor(color);v.setTextSize(size);v.setIncludeFontPadding(false);v.setTypeface(Typeface.create("sans-serif",0));return v;}
    private TextView smallLabel(String s){return text(s,11,MUTED);}private void gap(LinearLayout p,int h){p.addView(new View(this),new LinearLayout.LayoutParams(1,dp(h)));}
    private Button button(String s,boolean primary){Button b=new Button(this);b.setText(ui(s));b.setAllCaps(false);b.setTextSize(14);b.setTextColor(primary?BG:TEXT);b.setPadding(dp(10),0,dp(10),0);b.setBackground(buttonState(primary?ACCENT:CARD,primary?0xffdbe8f4:0xff2e3a46));return b;}
    private StateListDrawable buttonState(int normal,int pressed){StateListDrawable d=new StateListDrawable();d.addState(new int[]{android.R.attr.state_pressed},shape(pressed,10,ACCENT));d.addState(new int[]{android.R.attr.state_focused},shape(pressed,10,ACCENT));d.addState(new int[]{},shape(normal,10,BORDER));return d;}
    private GradientDrawable shape(int color,int radius,int border){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));if(border!=0)d.setStroke(dp(1),border);return d;}
    private FrameLayout.LayoutParams fill(){return new FrameLayout.LayoutParams(-1,-1);}private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}private void toast(String s){message("안내",s,"확인",null);}
    private String effectName(String id){String[] ids={"turbo","bov","backfire","pops","antilag","shift","transmission","supercharger","limiter","ev"};String[] names={"터보 회전음","블로오프음","백파이어음","팝앤뱅 · 버블링","안티랙 효과음","변속음 · 크랙","변속기 와인음","슈퍼차저 회전음","리미터 효과음","전기차 모터 · 후진음"};for(int i=0;i<ids.length;i++)if(ids[i].equals(id))return names[i];return id;}
    private String effectTag(String id){return id.equals("bov")?"PRESSURE RELEASE":id.equals("pops")?"OVERRUN":id.toUpperCase(Locale.ROOT);}
    private String effectNote(String id){return id.equals("pops")||id.equals("antilag")?"백파이어 소재 공유 · 발생 조건별 가상 연출":"RPM · 페달 · 기어에 따라 반응합니다.";}

    private final class SnapPager extends HorizontalScrollView {
        private float downX;SnapPager(Context c){super(c);setHorizontalScrollBarEnabled(false);setFillViewport(true);setOverScrollMode(OVER_SCROLL_NEVER);}
        @Override public boolean onInterceptTouchEvent(MotionEvent e){if(e.getAction()==MotionEvent.ACTION_DOWN)downX=e.getX();return super.onInterceptTouchEvent(e);}
        @Override protected void onScrollChanged(int x,int y,int oldX,int oldY){super.onScrollChanged(x,y,oldX,oldY);int w=getWidth();if(w>0){ensurePage(x/w);ensurePage(x/w+1);}}
        private int restore=-1;
        void sizePages(){sizePages(getWidth());}
        void sizePages(int width){ViewGroup rail=(ViewGroup)getChildAt(0);if(width<=0)return;for(int i=0;i<rail.getChildCount();i++){View host=rail.getChildAt(i);ViewGroup.LayoutParams lp=host.getLayoutParams();if(lp.width!=width||lp.height!=-1)host.setLayoutParams(new LinearLayout.LayoutParams(width,-1));}}
        void restorePage(int n){restore=n;ensurePage(n);requestLayout();}
        void selectPage(int n){ensurePage(n);if(getWidth()==0){restorePage(n);return;}smoothScrollTo(n*getWidth(),0);}
        @Override protected void onMeasure(int width,int height){sizePages(View.MeasureSpec.getSize(width));super.onMeasure(width,height);}
        @Override protected void onLayout(boolean changed,int l,int t,int r,int b){super.onLayout(changed,l,t,r,b);if(restore>=0&&getWidth()>0){int target=restore;restore=-1;ensurePage(target);scrollTo(target*getWidth(),0);invalidate();}}
        @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){super.onSizeChanged(w,h,oldW,oldH);if(w!=oldW)restore=page;}
        @Override public boolean onTouchEvent(MotionEvent e){if(e.getAction()==MotionEvent.ACTION_DOWN)downX=e.getX();if(e.getAction()==MotionEvent.ACTION_UP||e.getAction()==MotionEvent.ACTION_CANCEL){int w=getWidth();if(w>0){float delta=downX-e.getX();int target=Math.round(getScrollX()/(float)w);if(Math.abs(delta)>w*.12f)target=page+(delta>0?1:-1);setPage(target);}return true;}return super.onTouchEvent(e);}
        @Override public void fling(int velocity){setPage(page+(velocity>0?1:-1));}
    }
    private static final class PowerGlyph extends android.graphics.drawable.Drawable {
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);private final int size;
        PowerGlyph(int s,int color){size=s;p.setColor(color);p.setStrokeWidth(s*.09f);p.setStrokeCap(Paint.Cap.ROUND);p.setStyle(Paint.Style.STROKE);}
        @Override public void draw(Canvas c){android.graphics.Rect b=getBounds();float x=b.left,y=b.top,w=b.width(),h=b.height();c.drawArc(new RectF(x+w*.16f,y+h*.18f,x+w*.84f,y+h*.88f),-48,276,false,p);c.drawLine(x+w*.5f,y+h*.08f,x+w*.5f,y+h*.47f,p);}
        @Override public void setAlpha(int a){p.setAlpha(a);}@Override public void setColorFilter(android.graphics.ColorFilter f){p.setColorFilter(f);}@Override public int getOpacity(){return android.graphics.PixelFormat.TRANSLUCENT;}@Override public int getIntrinsicWidth(){return size;}@Override public int getIntrinsicHeight(){return size;}
    }
    private final class RpmTrace extends View {final RectF bar=new RectF();
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);private double rpm;private boolean on;RpmTrace(Context c){super(c);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}void setRpm(double r,boolean active){double next=Double.isNaN(r)?0:r;if(on==active&&(int)(34*rpm/8000)==(int)(34*next/8000))return;rpm=next;on=active;invalidate();}
        @Override protected void onDraw(Canvas c){float count=34,gap=getWidth()/count;for(int i=0;i<count;i++){paint.setColor(on&&i<count*Math.min(1,rpm/8000)?ACCENT:BORDER);float h=getHeight()*(.28f+.72f*i/count);bar.set(i*gap,getHeight()-h,i*gap+gap*.48f,getHeight());c.drawRoundRect(bar,dp(2),dp(2),paint);}}
    }
}
