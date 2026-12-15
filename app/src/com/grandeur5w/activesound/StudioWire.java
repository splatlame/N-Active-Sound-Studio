package com.grandeur5w.activesound;
import org.json.*;import java.io.*;import java.util.*;import java.util.zip.*;
/** Private, bounded UI protocol; no PCM and no static car/image catalog crosses Binder. */
final class StudioWire {
 static final int HELLO=1,HIDE=2,ACTION=3,MODEL=4,STATE=5,MAX_PACKET=256*1024,MAX_JSON=2*1024*1024;
 static final String[] STATE_KEYS={"state","storage","master","muted","commandRevision","noticeId","noticeText","presetNumber","soundView","eShift","evolution","autoStart"};
 static boolean action(String action){return Arrays.asList("presetSave","presetSelect","effectReset","revMode","revStart","revHold","revEnd","revBrakeStart","revBrakeHold","revBrakeEnd","soundView","eShift","evolution","autoStart","power","car","slot","configuration","custom","master","masterMute","mute","reset","channel","effect","effectsOff","preview","stopPreview","storageCheck","storageSelect","compatibilityExport").contains(action);}
 static final String[] EFFECT_KEYS={"id","volume","intensity","frequency","length","sampleLength"};
 static JSONObject project(JSONObject source,boolean full)throws JSONException{
  JSONObject out=new JSONObject();if(full){Iterator<String> keys=source.keys();while(keys.hasNext()){String key=keys.next();if(!key.equals("brands")&&!key.equals("vehicles")&&!key.equals("rawMaterials"))out.put(key,source.opt(key));}}
  else{for(String key:STATE_KEYS)out.put(key,source.opt(key));for(String key:new String[]{"engine","exhaust"}){JSONObject bus=source.optJSONObject(key);if(bus!=null)out.put(key,new JSONObject().put("volume",bus.opt("volume")).put("enabled",bus.opt("enabled")));}
   JSONArray from=source.optJSONArray("effects"),effects=new JSONArray();if(from!=null)for(int i=0;i<from.length();i++){JSONObject row=new JSONObject(),f=from.getJSONObject(i);for(String key:EFFECT_KEYS)if(f.has(key))row.put(key,f.opt(key));effects.put(row);}out.put("effects",effects);
  }return out;
 }
 static JSONObject layout(JSONObject source)throws JSONException{JSONObject out=project(source,true);for(String key:STATE_KEYS)out.remove(key);return out;}
 static byte[] encode(JSONObject value,boolean compressed)throws Exception{if(!compressed)return StudioStateCodec.encode(value);byte[] raw=value.toString().getBytes("UTF-8");if(raw.length>MAX_JSON)throw new IOException("UI JSON limit");if(!compressed)return bounded(raw);ByteArrayOutputStream out=new ByteArrayOutputStream();GZIPOutputStream gzip=new GZIPOutputStream(out);gzip.write(raw);gzip.close();return bounded(out.toByteArray());}
 static byte[] bounded(byte[] raw)throws IOException{if(raw.length>MAX_PACKET)throw new IOException("UI packet limit");return raw;}
 static JSONObject decode(byte[] packet,boolean compressed)throws Exception{if(!compressed){if(packet==null)throw new IOException("Missing UI state");return StudioStateCodec.decode(packet);}if(packet==null)throw new IOException("Missing UI packet");bounded(packet);InputStream in=compressed?new GZIPInputStream(new ByteArrayInputStream(packet)):new ByteArrayInputStream(packet);ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1){if(out.size()+n>MAX_JSON)throw new IOException("UI inflate limit");out.write(b,0,n);}in.close();return new JSONObject(new String(out.toByteArray(),"UTF-8"));}
 static void merge(JSONObject into,JSONObject from)throws JSONException{Iterator<String> fields=from.keys();while(fields.hasNext()){String field=fields.next();into.put(field,from.opt(field));}}
 static void apply(JSONObject model,JSONObject update,boolean full)throws JSONException{
  Iterator<String> keys=update.keys();while(keys.hasNext()){String key=keys.next();
   if(!full&&(key.equals("engine")||key.equals("exhaust"))){JSONObject into=model.optJSONObject(key),from=update.optJSONObject(key);if(into!=null&&from!=null){merge(into,from);continue;}}
   if(!full&&key.equals("effects")){JSONArray into=model.optJSONArray(key),from=update.optJSONArray(key);if(into!=null&&from!=null){for(int i=0;i<from.length();i++){JSONObject change=from.getJSONObject(i);for(int j=0;j<into.length();j++){JSONObject row=into.getJSONObject(j);if(row.optString("id").equals(change.optString("id"))){merge(row,change);break;}}}continue;}}
   model.put(key,update.opt(key));
  }
 }
}
