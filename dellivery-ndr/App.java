import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

public class App {
  // UNVERIFIED: check these against the sandbox docs before using live mode.
  static final String BASE="https://d2fx6o52qv8n2b.cloudfront.net", LIST="/v1/ndr?page=", PIN="/v1/pincodes/",
    REATTEMPT="/v1/ndr/%s/reattempt", ADDRESS="/v1/ndr/%s/address", PREPAID="/v1/ndr/%s/payment-link",
    RTO="/v1/ndr/%s/rto", OPTOUT="/v1/ndr/%s/opt-out";
  static final String KEY=System.getenv("TMS_KEY"); // unset = simulation, nothing leaves the machine
  static final ZoneId IST=ZoneId.of("Asia/Kolkata");
  static final HttpClient HTTP=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
  static final Map<String,Case> CASES=new LinkedHashMap<>();
  static final Set<String> OPTED=new HashSet<>();
  static final Path OPT_FILE=Path.of("optouts.txt");
  static long lastCall;

  static class Case{
    String id,name,phone,lang,status="OPEN",pending; boolean human,reminded; Instant last=Instant.now();
    List<String> turns=new ArrayList<>(),log=new ArrayList<>(); Map<String,String> d;
    void say(String m){log.add("Bot: "+m);last=Instant.now();}
  }

  static String msg(String lang,String k){
    String[] m=switch(k){
      case "hello"->new String[]{"your delivery failed. Reply with a new day and time, a corrected address, or ask to pay online. Reply STOP to opt out.","आपकी डिलीवरी नहीं हो पाई। नया दिन/समय, सही पता लिखें या ऑनलाइन भुगतान चुनें। बंद करने के लिए STOP लिखें।","உங்கள் டெலிவரி தோல்வியடைந்தது. புதிய நாள்/நேரம் அல்லது சரியான முகவரியை அனுப்புங்கள். நிறுத்த STOP."};
      case "confirm"->new String[]{"Please confirm (yes/no): ","कृपया पुष्टि करें (हाँ/नहीं): ","உறுதிப்படுத்தவும் (ஆம்/இல்லை): "};
      case "address"->new String[]{"Please send house number, landmark and a valid 6-digit pincode.","मकान नंबर, लैंडमार्क और सही 6 अंकों का पिनकोड भेजें।","வீட்டு எண், அடையாளம், சரியான 6 இலக்க பின்கோடு அனுப்புங்கள்."};
      case "done"->new String[]{"Done, your request is recorded.","आपका अनुरोध दर्ज हो गया है।","உங்கள் கோரிக்கை பதிவு செய்யப்பட்டது."};
      case "nopromise"->new String[]{"Sorry, we cannot offer discounts or refunds here. Should we deliver, or return it?","माफ़ कीजिए, छूट या रिफंड नहीं दे सकते। डिलीवर करें या वापस?","மன்னிக்கவும், தள்ளுபடி வழங்க முடியாது. டெலிவரி செய்யவா?"};
      case "team"->new String[]{"Sorry for the trouble. Our team will take it from here.","असुविधा के लिए खेद है। हमारी टीम आगे देखेगी।","சிரமத்திற்கு வருந்துகிறோம். எங்கள் குழு பார்த்துக்கொள்ளும்."};
      default->new String[]{"I can only help with this delivery. When should we come?","मैं सिर्फ़ इस डिलीवरी में मदद कर सकता हूँ। कब आएँ?","இந்த டெலிவரிக்கு மட்டுமே உதவ முடியும். எப்போது வரலாம்?"};
    };
    return m[lang.equals("hi")?1:lang.equals("ta")?2:0];
  }

  static HttpResponse<String> call(String method,String path,String body,String idem)throws Exception{
    Exception err=null;
    for(int i=0;i<4;i++){
      synchronized(HTTP){long w=lastCall+2100-System.currentTimeMillis(); if(w>0)Thread.sleep(w); lastCall=System.currentTimeMillis();}
      try{
        var b=HttpRequest.newBuilder(URI.create(BASE+path)).timeout(Duration.ofSeconds(20))
          .header("Authorization","Bearer "+KEY).header("Content-Type","application/json");
        if(idem!=null)b.header("Idempotency-Key",idem); // same key on every retry
        var r=HTTP.send(b.method(method,HttpRequest.BodyPublishers.ofString(body)).build(),HttpResponse.BodyHandlers.ofString());
        if(r.statusCode()<500&&r.statusCode()!=429)return r;
        err=new IOException("HTTP "+r.statusCode());
      }catch(IOException e){err=e;}
      Thread.sleep(1000L<<i);
    }
    throw err;
  }

  static boolean write(Case c,String path,String body){
    String idem=UUID.nameUUIDFromBytes((c.id+path+body).getBytes(StandardCharsets.UTF_8)).toString();
    c.log.add("TMS: "+String.format(path,c.id)+(KEY==null?" (simulated)":""));
    if(KEY==null)return true;
    try{return call("POST",String.format(path,c.id),body,idem).statusCode()<300;}catch(Exception e){return false;}
  }
  static String js(String s){return "\""+String.valueOf(s).replace("\\","\\\\").replace("\"","\\\"")+"\"";}

  static void finish(Case c,boolean ok,String status){c.status=ok?status:"HANDOFF";c.say(msg(c.lang,ok?"done":"team"));}

  static void execute(Case c){
    var d=c.d; c.pending=null;
    switch(d.get("action")){
      case "reattempt"->finish(c,write(c,REATTEMPT,"{\"date\":"+js(d.get("date"))+",\"slot\":"+js(d.get("slot"))+"}"),"RESCUE_REQUESTED");
      case "address_update"->{
        boolean served=true;
        if(KEY!=null)try{served=call("GET",PIN+d.get("pincode"),"",null).statusCode()==200;}catch(Exception e){served=false;}
        if(!served){c.say(msg(c.lang,"address"));return;}
        finish(c,write(c,ADDRESS,"{\"line1\":"+js(d.get("line1"))+",\"landmark\":"+js(d.get("landmark"))+",\"pincode\":"+js(d.get("pincode"))+"}"),"RESCUE_REQUESTED");
      }
      case "prepaid"->finish(c,write(c,PREPAID,"{}"),"RESCUE_REQUESTED");
      default->finish(c,write(c,RTO,"{}"),"RTO");
    }
  }

  static synchronized void reply(Case c,String text){
    c.log.add("Customer: "+text); c.last=Instant.now(); c.turns.add(text);
    if(NdrEngine.decide(List.of(text)).get("action").equals("opt_out")){
      c.status="OPTED_OUT"; OPTED.add(c.phone); write(c,OPTOUT,"{}");
      try{Files.write(OPT_FILE,OPTED);}catch(IOException e){c.log.add("Could not save opt-out");}
      return;
    }
    if(c.human||!c.status.equals("OPEN"))return;
    if(text.matches("(?iu)^\\s*(yes|haan|ha\\b|हाँ|ஆம்).*")&&c.pending!=null){execute(c);return;}
    if(text.matches("(?iu)^\\s*(no\\b|nahi\\b|नहीं$|இல்லை).*")&&c.pending!=null){c.status="HANDOFF";c.say(msg(c.lang,"team"));return;}
    if(text.matches(".*[\\u0B80-\\u0BFF].*"))c.lang="ta"; else if(text.matches(".*[\\u0900-\\u097F].*"))c.lang="hi";
    var d=NdrEngine.decide(List.of(text));
    boolean fixing=c.d!=null&&c.d.get("action").equals("address_update")&&d.get("action").equals("redirect")&&text.matches(".*\\d{5,6}.*");
    if(fixing)d=NdrEngine.decide(c.turns.subList(c.turns.indexOf(c.d.get("source")),c.turns.size()));
    String a=d.get("action");
    if(a.equals("redirect")){c.say(msg(c.lang,"other"));return;}
    if(a.equals("no_promise")){c.say(msg(c.lang,"nopromise"));return;}
    if(a.equals("close_politely")){c.status="HANDOFF";c.say(msg(c.lang,"team"));return;}
    d.put("source",fixing?c.d.get("source"):text); c.d=d; c.pending=null;
    if(a.equals("reattempt")){
      LocalDate today=LocalDate.now(IST),day=today.plusDays(Long.parseLong(d.get("day_offset")));
      if(day.getDayOfWeek()==DayOfWeek.SUNDAY)day=day.plusDays(1);
      if(!NdrEngine.slotAllowed(today,day)){c.status="HANDOFF";c.say(msg(c.lang,"team"));return;}
      d.put("date",day.toString());
    }
    if(a.equals("address_update")&&(d.get("line1")==null||d.get("pincode")==null)){c.say(msg(c.lang,"address"));return;}
    if(a.equals("prepaid")){execute(c);return;}
    c.pending=a;
    String what=a.equals("reattempt")?d.get("date")+" "+d.get("slot"):a.equals("rto")?"return to seller":d.get("line1")+", "+d.get("landmark")+", "+d.get("pincode");
    c.say(msg(c.lang,"confirm")+what);
  }

  static synchronized void add(String row){
    String id=NdrEngine.group(row,"\"ndr_id\":\\s*\"([^\"]+)\"");
    if(id==null||CASES.containsKey(id))return;
    Case c=new Case(); c.id=id;
    c.name=NdrEngine.group(row,"\"name\":\\s*\"([^\"]+)\""); c.phone=NdrEngine.group(row,"\"phone\":\\s*\"([^\"]+)\"");
    c.lang=NdrEngine.group(row,"\"preferred_language\":\\s*\"([^\"]+)\"");
    if(c.lang==null)c.lang=NdrEngine.has(row,"Chennai|Coimbatore|Madurai")?"ta":"en";
    if(OPTED.contains(c.phone))c.status="OPTED_OUT"; else c.say(msg(c.lang,"hello"));
    CASES.put(id,c);
  }

  static void load()throws Exception{
    if(KEY==null){Files.readAllLines(Path.of("data/ndr_events.jsonl")).stream().limit(100).forEach(App::add);return;}
    for(int page=1;page<=40;page++){
      var r=call("GET",LIST+page,"",null);
      if(r.statusCode()!=200)throw new IOException("Feed returned "+r.statusCode());
      var rows=r.body().split("(?=\\{\\s*\"ndr_id\")");
      if(rows.length<2)break;
      for(String s:rows)add(s);
    }
  }

  static synchronized void tick(){
    for(Case c:CASES.values()){
      if(!c.status.equals("OPEN")||c.human||Duration.between(c.last,Instant.now()).toMinutes()<30)continue;
      if(c.reminded)c.status="HANDOFF"; else{c.reminded=true;c.say(msg(c.lang,"hello"));}
    }
  }

  static String esc(String s){return String.valueOf(s).replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;");}

  static synchronized String page(String id){
    var h=new StringBuilder("<meta charset=utf-8><meta name=viewport content='width=device-width'><style>body{font-family:sans-serif;max-width:700px;margin:auto;padding:12px}</style>");
    Case c=CASES.get(id);
    if(c==null){
      var n=new TreeMap<String,Integer>(); CASES.values().forEach(x->n.merge(x.status,1,Integer::sum));
      h.append("<h2>NDR desk</h2><p>").append(n).append("<p>LLM cost: ₹0 (messaging fees not included)");
      for(Case x:CASES.values())h.append("<p><a href='/?id=").append(esc(x.id)).append("'>").append(esc(x.id)).append("</a> ").append(esc(x.name)).append(" · ").append(x.status).append(x.human?" · taken over":"");
      return h.toString();
    }
    h.append("<a href=/>Back</a><h3>").append(esc(c.name)).append(" · ").append(c.status).append("</h3>");
    c.log.forEach(l->h.append("<p>").append(esc(l)));
    h.append("<form method=post><input type=hidden name=id value='").append(esc(id)).append("'><input name=text size=30> <button name=as value=customer>Send as customer (demo)</button> <button name=as value=agent>Take over / send as agent</button></form>");
    return h.toString();
  }

  public static void main(String[] a)throws Exception{
    if(Files.exists(OPT_FILE))OPTED.addAll(Files.readAllLines(OPT_FILE));
    var server=HttpServer.create(new InetSocketAddress("127.0.0.1",8080),0);
    server.createContext("/",x->{
      if(x.getRequestMethod().equals("POST")){
        var f=new HashMap<String,String>();
        for(String p:new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8).split("&")){
          var kv=p.split("=",2); if(kv.length==2)f.put(kv[0],URLDecoder.decode(kv[1],StandardCharsets.UTF_8));
        }
        Case c=CASES.get(f.get("id")); String t=f.getOrDefault("text","");
        if(c!=null){
          if("agent".equals(f.get("as"))){c.human=true; if(!t.isBlank()&&!c.status.equals("OPTED_OUT"))c.log.add("Agent: "+t);}
          else if(!t.isBlank())reply(c,t);
        }
        x.getResponseHeaders().add("Location",c==null?"/":"/?id="+c.id); x.sendResponseHeaders(303,-1);
      }else{
        String q=x.getRequestURI().getQuery();
        byte[] b=page(q==null?"":q.replace("id=","")).getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().add("Content-Type","text/html; charset=utf-8"); x.sendResponseHeaders(200,b.length); x.getResponseBody().write(b);
      }
      x.close();
    });
    server.start();
    System.out.println("Dashboard on port 8080, mode: "+(KEY==null?"SIMULATION":"LIVE"));
    var timer=Executors.newScheduledThreadPool(2);
    timer.scheduleWithFixedDelay(()->{try{load();}catch(Exception e){System.out.println("Poll failed: "+e);}},0,5,TimeUnit.MINUTES);
    timer.scheduleWithFixedDelay(App::tick,1,1,TimeUnit.MINUTES);
  }
}
