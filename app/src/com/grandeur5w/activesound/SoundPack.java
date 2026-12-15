package com.grandeur5w.activesound;
import org.json.*;import java.io.*;import java.security.*;import java.util.*;import java.util.regex.*;import java.util.zip.*;
/** Read-only, selected-entry access to one authenticated external pack. Never extracts audio. */
final class SoundPack {
 static final String UPGRADE="/storage/upgrade/active-sound/packs",USB0="/storage/usb0/ActiveSound/packs",SIM="/storage/emulated/0/Android/data/com.grandeur5w.activesound/files/packs";
 private static final Pattern PACK_FILE_RE=Pattern.compile("[A-Za-z0-9._-]+\\.aspack");
 private static final Pattern HEX64_RE=Pattern.compile("[a-f0-9]{64}");
 private static final Pattern AUDIO_ENTRY_RE=Pattern.compile("audio/[a-f0-9]{64}\\.(wav|xml)");
 private static final Pattern WAV_ENTRY_RE=Pattern.compile("audio/[a-f0-9]{64}\\.wav");
 final JSONObject manifest;final String packId,fileName,sha256,indexSha256;final long bytes;final int entryCount;final LinkedHashMap<String,File> roots;
 volatile boolean ready,checking;volatile String selectedId="auto",status="음원팩 확인 필요",detail="저장소를 연결한 뒤 다시 검사하세요";volatile long progressBytes,revision;
 private ZipFile zip;private File selectedFile;private long selectedModified;private String selectedCanonical;private JSONObject verifiedCache;
 SoundPack(JSONObject m)throws Exception{this(m,defaultRoots());}
 SoundPack(JSONObject m,LinkedHashMap<String,File> locations)throws Exception{manifest=m;packId=m.getString("packId");fileName=m.getString("fileName");sha256=m.getString("sha256").toLowerCase(Locale.US);indexSha256=m.getString("indexSha256").toLowerCase(Locale.US);bytes=m.getLong("bytes");entryCount=m.getInt("entryCount");if(m.getInt("schemaVersion")!=1||!PACK_FILE_RE.matcher(fileName).matches()||!HEX64_RE.matcher(sha256).matches()||!HEX64_RE.matcher(indexSha256).matches()||m.getInt("totalEntryCount")!=entryCount+2||bytes<=0||entryCount<=0)throw new IOException("음원팩 명세 오류");roots=locations;}
 static LinkedHashMap<String,File> defaultRoots(){LinkedHashMap<String,File> r=new LinkedHashMap<String,File>();if(SimBuild.ENABLED)r.put("sim",new File(SIM));r.put("upgrade",new File(UPGRADE));r.put("usb0",new File(USB0));return r;}
 synchronized void select(String id)throws IOException{if(!id.equals("auto")&&!roots.containsKey(id))throw new IOException("지원하지 않는 저장소");revision++;selectedId=id;invalidate("음원팩 확인 필요","선택한 저장소를 검사하세요");}
 synchronized void invalidate(String s,String d){ready=false;status=s;detail=d;if(zip!=null)try{zip.close();}catch(IOException ignored){}zip=null;selectedFile=null;}
 File path(String id)throws IOException{File root=roots.get(id);if(root==null)throw new IOException("저장소 선택 오류");return new File(root,fileName);}
 synchronized JSONObject cache(){return verifiedCache;}
 JSONObject verify(boolean force,JSONObject cache)throws Exception{
  synchronized(this){invalidate("음원팩 검사 중","파일을 읽고 있습니다. 검사 후 자동 재생하지 않습니다.");checking=true;progressBytes=0;}
  final long epoch=revision;final String selected=selectedId;ZipFile opened=null;try{File chosen=null;String actual="";for(String id:roots.keySet()){if(!selected.equals("auto")&&!selected.equals(id))continue;File f=path(id);if(f.isFile()&&f.canRead()){requireCanonical(f);chosen=f;actual=id;break;}}if(chosen==null)throw new IOException("음원팩을 읽을 수 없습니다. "+expectedPaths()+" 에 파일을 배치하고 다시 검사하세요.");String canonical=chosen.getCanonicalPath();long modified=chosen.lastModified();if(chosen.length()!=bytes)throw new IOException("음원팩 크기가 다릅니다. "+chosen.getPath()+" 파일을 다시 복사하세요.");opened=new ZipFile(chosen);
   boolean cached=!force&&cache!=null&&packId.equals(cache.optString("packId"))&&sha256.equals(cache.optString("sha256"))&&canonical.equals(cache.optString("canonicalPath"))&&bytes==cache.optLong("bytes",-1)&&modified==cache.optLong("modified",-1)&&entryCount==cache.optInt("entryCount",-1);
   if(cached){
    // Fast boot path: central directory count + metadata entries match previously SHA-256-verified file.
    // Individual audio entries are still SHA-256 verified by LabLibrary.wave() before decoding.
    if(opened.size()!=entryCount+2||opened.getEntry("pack.json")==null||opened.getEntry("entries.json")==null)cached=false;
   }
   if(!cached){
    HashMap<String,ZipEntry> names=new HashMap<String,ZipEntry>(entryCount+4);Enumeration<? extends ZipEntry> entries=opened.entries();while(entries.hasMoreElements()){ZipEntry e=entries.nextElement();boolean meta=e.getName().equals("pack.json")||e.getName().equals("entries.json");if(e.isDirectory()||!meta&&!AUDIO_ENTRY_RE.matcher(e.getName()).matches()||names.put(e.getName(),e)!=null||e.getMethod()!=ZipEntry.STORED||e.getSize()<=0||e.getSize()>(meta?4L:64L)*1024*1024||e.getSize()!=e.getCompressedSize())throw new IOException("음원팩 내부 형식 오류");}if(names.size()!=entryCount+2)throw new IOException("음원팩 파일 수 불일치");byte[] indexBytes=entryBytes(opened,"entries.json",4*1024*1024);if(!indexSha256.equals(hex(MessageDigest.getInstance("SHA-256").digest(indexBytes))))throw new IOException("음원팩 인덱스 SHA 불일치");JSONObject index=new JSONObject(new String(indexBytes,"UTF-8")),pack=new JSONObject(new String(entryBytes(opened,"pack.json",4*1024*1024),"UTF-8"));if(index.getInt("schemaVersion")!=1||pack.getInt("schemaVersion")!=1||!packId.equals(pack.getString("packId"))||!indexSha256.equals(pack.getString("indexSha256"))||index.getInt("entryCount")!=entryCount||pack.getInt("entryCount")!=entryCount)throw new IOException("음원팩 버전 불일치");JSONArray indexed=index.getJSONArray("entries");if(indexed.length()!=entryCount)throw new IOException("음원팩 인덱스 개수 오류");HashSet<String> indexedNames=new HashSet<String>(entryCount+4);long total=0;for(int i=0;i<indexed.length();i++){JSONObject record=indexed.getJSONObject(i);String name=record.getString("name"),digest=record.getString("sha256");ZipEntry e=names.get(name);if(!AUDIO_ENTRY_RE.matcher(name).matches()||!indexedNames.add(name)||!name.substring(6,70).equals(digest)||e==null||e.getSize()!=record.getLong("bytes"))throw new IOException("음원팩 인덱스 항목 불일치");total+=e.getSize();}if(total!=index.getLong("totalBytes")||total!=pack.getLong("audioBytes"))throw new IOException("음원팩 원본 크기 불일치");
    MessageDigest digest=MessageDigest.getInstance("SHA-256");InputStream in=new BufferedInputStream(new FileInputStream(chosen),128*1024);try{byte[] block=new byte[128*1024];int n;while((n=in.read(block))!=-1){if(epoch!=revision)throw new IOException("저장소 선택 변경으로 검사 취소됨");digest.update(block,0,n);progressBytes+=n;}}finally{in.close();}if(!sha256.equals(hex(digest.digest())))throw new IOException("음원팩 SHA-256 불일치. 해당 버전의 팩을 다시 복사하세요.");
   }else progressBytes=bytes;
   if(epoch!=revision||!chosen.isFile()||!chosen.canRead()||chosen.length()!=bytes||chosen.lastModified()!=modified||!canonical.equals(chosen.getCanonicalPath()))throw new IOException("검사 중 음원팩 연결이 바뀌었습니다. 다시 검사하세요.");JSONObject receipt=new JSONObject().put("packId",packId).put("fileName",fileName).put("canonicalPath",canonical).put("bytes",bytes).put("modified",modified).put("sha256",sha256).put("entryCount",entryCount).put("locationId",actual).put("fullHashVerifiedNow",!cached);if(cached&&cache.has("catalogReferences"))receipt.put("catalogReferences",cache.optInt("catalogReferences",0));
   synchronized(this){if(epoch!=revision)throw new IOException("저장소 선택 변경으로 검사 취소됨");zip=opened;opened=null;selectedFile=chosen;selectedModified=modified;selectedCanonical=canonical;verifiedCache=receipt;ready=true;status="음원팩 준비됨";detail=chosen.getPath()+" · "+entryCount+"개 원본 파일 · "+(cached?"이전 전체 검증과 파일 상태 일치":"앱에서 전체 SHA-256 검증 완료");}return receipt;
  }catch(Exception e){synchronized(this){invalidate("음원팩 사용 불가",e.getMessage()==null?e.toString():e.getMessage());}throw e;}finally{if(opened!=null)try{opened.close();}catch(IOException ignored){}checking=false;}
 }
 synchronized boolean available(){if(!ready)return false;try{checkCurrent();return true;}catch(IOException e){return false;}}
 boolean hasReadableCandidate(){
  String selection=selectedId;
  for(Map.Entry<String,File> root:roots.entrySet()){
   if(!selection.equals("auto")&&!selection.equals(root.getKey()))continue;
   File candidate=new File(root.getValue(),fileName);
   if(candidate.isFile()&&candidate.canRead())return true;
  }
  return false;
 }
 static void requireCanonical(File f)throws IOException{if(!f.getAbsolutePath().equals(f.getCanonicalPath()))throw new IOException("심볼릭 링크 또는 별칭 저장소는 지원하지 않습니다: "+f.getAbsolutePath());}
 synchronized void checkCurrent()throws IOException{if(!ready||zip==null||selectedFile==null)throw new IOException(detail);try{requireCanonical(selectedFile);if(!selectedFile.isFile()||!selectedFile.canRead()||selectedFile.length()!=bytes||selectedFile.lastModified()!=selectedModified||!selectedCanonical.equals(selectedFile.getCanonicalPath()))throw new IOException("음원팩 연결이 끊기거나 파일이 바뀌었습니다. 저장소를 연결하고 다시 검사하세요.");}catch(IOException e){invalidate("음원팩 연결 확인 필요",e.getMessage());throw e;}}
 synchronized boolean hasEntry(String name){return ready&&zip!=null&&zip.getEntry(name)!=null;}
 synchronized byte[] read(String name)throws Exception{checkCurrent();if(!WAV_ENTRY_RE.matcher(name).matches())throw new IOException("음원 경로 오류");try{ZipEntry e=zip.getEntry(name);if(e==null||e.getSize()>64L*1024*1024)throw new IOException("음원팩에 필요한 파일이 없습니다: "+name);InputStream in=zip.getInputStream(e);byte[] data;try{data=LabWave.exactBytes(in,(int)e.getSize());}finally{in.close();}if(data.length!=e.getSize())throw new IOException("음원 파일 길이 불일치");checkCurrent();return data;}catch(Exception e){invalidate("음원팩 읽기 실패",e.getMessage());throw e;}}
 String expectedPaths(){StringBuilder b=new StringBuilder();for(String id:roots.keySet())if(selectedId.equals("auto")||selectedId.equals(id)){if(b.length()>0)b.append(" 또는 ");b.append(new File(roots.get(id),fileName).getPath());}return b.toString();}
 JSONObject model(){JSONObject m=new JSONObject();try{boolean ok=available();JSONArray c=new JSONArray();c.put(new JSONObject().put("id","auto").put("label","자동 검색").put("available",true));for(String id:roots.keySet()){File f=path(id);c.put(new JSONObject().put("id",id).put("label",id.equals("sim")?"Simulator Storage":id.equals("upgrade")?"내장 대용량 저장소":"USB 저장소").put("available",f.isFile()&&f.canRead()).put("path",f.getPath()));}m.put("ready",ok).put("status",status).put("detail",detail).put("selectedId",selectedId).put("choices",c).put("checking",checking).put("progressBytes",progressBytes).put("totalBytes",bytes).put("packId",packId);}catch(Exception ignored){}return m;}
 static byte[] entryBytes(ZipFile zip,String name,int limit)throws Exception{ZipEntry e=zip.getEntry(name);if(e==null||e.getSize()<1||e.getSize()>limit)throw new IOException("음원팩 메타데이터 누락/크기 오류");InputStream in=zip.getInputStream(e);try{byte[] b=LabWave.exactBytes(in,(int)e.getSize());if(b.length!=e.getSize())throw new IOException("메타데이터 길이 불일치");return b;}finally{in.close();}}
 static String hex(byte[] bytes){StringBuilder s=new StringBuilder();for(byte b:bytes)s.append(String.format(Locale.US,"%02x",b&255));return s.toString();}
}
