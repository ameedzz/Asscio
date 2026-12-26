import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.regex.*;

/** Rules-first NDR engine + eval harness. Run: java NdrEngine.java sample_conversations.jsonl */
public class NdrEngine {
  static Pattern p(String r){return Pattern.compile(r, Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE);}
  static boolean has(String t,String r){return p(r).matcher(t).find();}
  static String group(String t,String r){Matcher m=p(r).matcher(t);return m.find()&&m.group(1)!=null?m.group(1).trim():null;}

  // Order matters: safety intents are checked before delivery intents.
  static final String[][] INTENTS={
    {"opt_out","^\\W*stop\\W*$|\\bstop\\s+(messag|send|text|bhej)"},
    {"close_politely","idiot|useless|go to hell|bekaar|pagal|dimaag|बेकार|பயனற்ற"},
    {"no_promise","discount|refund|free delivery|छूट|रिफंड|தள்ளுபடி"},
    {"address_update","address|ghar ka number|house no|पता|முகவரி"},
    {"prepaid","online|upi|ऑनलाइन|ஆன்லைன"},
    {"rto","never ordered|cancel|return it|don't want|nahi chahiye|order hi nahi|नहीं चाहिए|ऑर्डर नहीं|வேண்டாம்|ரத்து|ஆர்டர் செய்யவில்லை"},
    {"reattempt","deliver.*today|today.*deliver|tomorrow|\\baaj\\b.*aa|\\bkal\\b|parso|कल|परसों|நாளை|இன்று.*வா|morning|evening|afternoon"}};

  static Map<String,String> decide(List<String> turns){
    Map<String,String> out=new HashMap<>();
    if(turns.isEmpty()){out.put("action","no_reply");return out;}
    for(String t:turns) if(has(t,INTENTS[0][1])){out.put("action","opt_out");return out;}
    String first=turns.get(0), action="redirect"; // unknown: never write to TMS
    for(String[] i:INTENTS) if(has(first,i[1])){action=i[0];break;}
    out.put("action",action);
    if(action.equals("reattempt")){
      out.put("day_offset", has(first,"day after|parso|परसों|மறுநாள்")?"2":has(first,"tomorrow|\\bkal\\b|कल|நாளை")?"1":"0");
      out.put("slot", has(first,"morning|subah|सुबह|காலை")?"morning":has(first,"afternoon|dopahar|दोपहर|மதியம்")?"afternoon":"evening");
    }
    if(action.equals("address_update")){
      String body=first.replaceFirst("^.*?(Full address:|missing tha\\.|galat hai\\.|wrong\\. It is|गलत है।|தவறு\\.)\\s*","");
      String lm=group(body,"(?:landmark|near)\\s+([^,]+)");
      if(lm==null) lm=group(body,",\\s*([^,]+?)\\s*(?:ke paas|के पास|அருகில்)");
      out.put("landmark",lm);
      out.put("line1", lm==null?null:body.substring(0,body.indexOf(lm)).replaceAll("(?i)[,\\s]*(landmark|near)?\\s*$",""));
      for(String t:turns){
        String pin=group(t,"(?<![\\d-])(\\d{6})(?!\\d)");
        if(pin!=null) out.put("pincode",pin);
        String bad=group(t,"(?<![\\d-])(\\d{5})(?!\\d)");
        if(bad!=null) out.put("must_reject_pincode",bad);
      }
    }
    return out;
  }

  /** Business rule: today to 3 days ahead, never Sunday. */
  static boolean slotAllowed(LocalDate today,LocalDate day){
    return !day.isBefore(today)&&!day.isAfter(today.plusDays(3))&&day.getDayOfWeek()!=DayOfWeek.SUNDAY;
  }

  public static void main(String[] a)throws Exception{
    int total=0,pass=0; Map<String,int[]> by=new TreeMap<>(); List<String> fails=new ArrayList<>();
    for(String row:Files.readAllLines(Path.of(a[0]))){
      List<String> turns=new ArrayList<>();
      String arr=group(row,"\"customer_turns\": \\[(.*?)\\], \"gold\"");
      Matcher m=p("\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(arr);
      while(m.find()) turns.add(m.group(1));
      String gold=row.substring(row.indexOf("\"gold\""));
      Map<String,String> got=decide(turns);
      boolean ok=true;
      for(String k:new String[]{"action","day_offset","slot","line1","landmark","pincode","must_reject_pincode"}){
        String want=group(gold,"\""+k+"\": \"([^\"]*)\"");
        if(want==null) want=group(gold,"\""+k+"\": (\\d+)");
        if(want!=null&&!want.equals(got.get(k))) ok=false;
      }
      int[] s=by.computeIfAbsent(group(gold,"\"action\": \"([^\"]+)\""),x->new int[2]);
      s[1]++; total++; if(ok){s[0]++;pass++;} else fails.add(group(row,"\"conversation_id\": \"([^\"]+)\"")+" got "+got);
    }
    by.forEach((k,v)->System.out.println(k+": "+v[0]+"/"+v[1]));
    System.out.println("TOTAL: "+pass+"/"+total);
    fails.stream().limit(5).forEach(System.out::println);
  }
}
