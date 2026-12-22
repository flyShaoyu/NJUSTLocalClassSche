import com.classsche.mobile.*;
import kotlin.Unit;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import kotlin.Pair;
import java.util.*;

/** Offline evaluation server: every POST is recorded; no university or credentials are used. */
public final class EvaluationCheck {
  static final String ROOT=TeachingEvaluationParser.ENTRY;
  static final String BASE="https://bkjw.njust.edu.cn/njlgdx/xspj/";
  static final TeachingEvaluationParser P=TeachingEvaluationParser.INSTANCE;
  static final TeachingEvaluationParser.Settings SETTINGS=new TeachingEvaluationParser.Settings(0,1,"按课堂实际情况评价");
  static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
  static void fails(Runnable action,String message){try{action.run();throw new AssertionError("Expected failure: "+message);}catch(IllegalStateException|IllegalArgumentException e){check(e.getMessage().contains(message),e.toString());}}
  static Document doc(String body,String url){return Jsoup.parse(body,url);}
  static String form(int id,String token){return "<form id=Form1 method=post action='xspj_save.do?course="+id+"'><input type=hidden name=token value='"+token+"'><input type=hidden name=issubmit value=0><input disabled name=disabled value=no><table id=table1>"+
    "<tr><td>教学内容</td><td><label><input type=radio name=q1 value=A>很符合</label><label><input type=radio name=q1 value=B checked>较符合</label></td></tr>"+
    "<tr><td>综合评价</td><td><label><input type=radio name=q2 value=A>很符合</label><label><input type=radio name=q2 value=B>较符合</label></td></tr></table>"+
    "<textarea name=comment required></textarea><select name=tag><option value=x selected>已选</option></select></form>";}
  static final class Journal implements EvaluationJournal {
    final Set<String> unknown=new HashSet<>(); boolean failWrite;
    public boolean uncertain(String key){return unknown.contains(key);}
    public void markUncertain(String key){if(failWrite)throw new IllegalStateException("journal failure");unknown.add(key);}
    public void confirmed(String key){unknown.remove(key);}
  }
  static final class Server implements EvaluationTransport {
    final Set<Integer> done=new HashSet<>(); final List<Integer> posts=new ArrayList<>();
    final List<Map<String,String>> payloads=new ArrayList<>();
    final Map<Integer,Integer> remainingStatusReads=new HashMap<>();
    final Set<Integer> failFirstAttempt=new HashSet<>();
    int token=0, listReads=0; boolean loginRequired,timeout,unchanged,unknownStatus,changed,changedTarget; Runnable onPost=()->{};
    public Document get(String url){
      if(url.equals(ROOT)){
        listReads++;
        if(loginRequired) return doc("<input type=password>",url);
        StringBuilder s=new StringBuilder("<h1>学生评教</h1><table><tr><th>课程名称</th><th>总评分</th><th>已评</th><th>是否提交</th><th>操作</th></tr>");
        for(int i=1;i<=2;i++) {
          int remaining=remainingStatusReads.getOrDefault(i,0);
          boolean complete=done.contains(i)&&remaining==0;
          if (done.contains(i)&&remaining>0) remainingStatusReads.put(i,remaining-1);
          String status=complete?"</td><td>98</td><td>是</td><td>是"
            :unknownStatus?"</td><td></td><td></td><td></td>":"</td><td></td><td>否</td><td>否";
          String mode = complete ? "zpf=98&type=view" : "zpf=&type=edit";
          s.append("<tr><td>课程").append(i).append(status)
            .append("</td><td>[<a href=\"javascript:openWindow('/njlgdx/xspj/xspj_edit.do?")
            .append("xnxq01id=term&pj01id=batch&pj0502id=category&jx02id=course&jx0404id=group&xsflid=class&")
            .append(mode).append("&jg0101id=").append(i).append("',1000,700)\">")
            .append(complete ? "查看" : "评价").append("</a>]</td></tr>");
        }
        return doc(s+"</table>",url);
      }
      int id=Integer.parseInt(url.substring(url.lastIndexOf('=')+1));
      String html=form(id,"fresh"+(++token));if(changed)html=html.replace("很符合","新选项");
      if(changedTarget)html=html.replace("xspj_save.do?course="+id,"xspj_save.do?course=999");
      return doc(html,url);
    }
    public Document post(String url,List<Pair<String,String>> fields,String charset){
      int id=Integer.parseInt(url.substring(url.lastIndexOf('=')+1));posts.add(id);
      Map<String,String> values=new HashMap<>();for(Pair<String,String> p:fields)values.put(p.getFirst(),p.getSecond());payloads.add(values);
      check(values.get("token").equals("fresh"+token),"must submit fresh hidden token");
      check(!values.containsKey("disabled"),"disabled field leaked");
      check(values.get("q1").equals("A")&&values.get("q2").equals("B"),"wrong ratings");
      check(values.get("issubmit").equals("1")&&values.get("comment").equals(SETTINGS.getComment()),"flags/comment missing");
      onPost.run();
      if(timeout||failFirstAttempt.remove(id))throw new IllegalStateException("connection timeout");
      if(!unchanged)done.add(id);
      return doc("<script>alert('保存成功')</script>",url);
    }
  }
  static TeachingEvaluationEngine engine(Server server,Journal journal,String[] session,long[] clock){
    return new TeachingEvaluationEngine(server,journal,()->Unit.INSTANCE,()->session[0],()->clock[0]);
  }
  static TeachingEvaluationEngine.Plan scan(TeachingEvaluationEngine engine){return engine.scan(SETTINGS,p->Unit.INSTANCE);}
  static TeachingEvaluationEngine.Outcome submit(TeachingEvaluationEngine engine,String id){return engine.submit(id,p->Unit.INSTANCE);}
  public static void main(String[] args){
    check(P.allowed(ROOT)&&!P.allowed("https://bkjw.njust.edu.cn.evil.test/njlgdx/xspj/xspj_find.do"),"origin guard");
    check(P.key(BASE+"xspj_edit.do?course=1&token=old").equals(P.key(BASE+"xspj_edit.do?token=new&course=1")),"transient token must not change durable course identity");
    check(P.listing(doc("<h1>学生评教</h1><table><tr><td>是否已完成</td><td>操作</td></tr><tr><td>是</td><td><a href='xspj_edit.do?course=1'>评价</a></td></tr></table>",ROOT)).getCourses().get(0).getCompleted(),"school yes/no status column must be read");
    var f=P.form(doc(form(1,"old"),BASE+"xspj_edit.do?course=1"),SETTINGS);
    check(f.getChoices().get(0).contains("很符合")&&f.getChoices().get(1).contains("较符合"),"preview labels");
    fails(()->P.form(doc(form(1,"old"),BASE+"xspj_edit.do?course=1"),new TeachingEvaluationParser.Settings(4,1,"")),"只有");
    fails(()->P.form(doc(form(1,"old").replace("xspj_save.do?course=1","https://evil.test/post"),ROOT),SETTINGS),"跳转错误");
    fails(()->P.form(doc(form(1,"old").replace("method=post","method=get"),ROOT),SETTINGS),"POST");
    fails(()->P.form(doc(form(1,"old"),ROOT),new TeachingEvaluationParser.Settings(0,1,"")),"必填");
    fails(()->P.form(doc(form(1,"old").replace("</form>","<input name=yzm></form>"),ROOT),SETTINGS),"验证码");
    System.out.println("PASS evaluation parser: labels, bounds, foreign action, method, required comment");
    String[] session={"one"};long[] clock={1000};Server s=new Server();Journal j=new Journal();var e=engine(s,j,session,clock);var plan=scan(e);
    check(plan.getCourses().size()==2&&s.posts.isEmpty()&&s.listReads==1&&s.token==2,"preview reads the list once and each form once");
    var first = plan.getCourses().get(0).getCourse();
    var otherCategory = P.listing(doc(new Server().get(ROOT).html().replace("pj0502id=category", "pj0502id=other"), ROOT));
    check(!first.getKey().equals(otherCategory.getCourses().get(0).getKey()), "Different evaluation categories must stay separate");
    Journal legacy = new Journal();
    legacy.markUncertain(P.key(first.getUrl()));
    var afterUpgrade = scan(engine(new Server(), legacy, session, clock));
    check(afterUpgrade.getCourses().size()==1 && afterUpgrade.getNotices().size()==1, "Respect pending entries from older versions");
    var out=submit(e,plan.getId());check(s.posts.equals(List.of(1,2))&&out.getItems().stream().allMatch(i->i.getState().equals("success"))&&j.unknown.isEmpty(),"sequential verified submit");
    check(s.listReads==4,"two pre-submit checks plus one shared verification, with no per-course polling");
    check(out.getAllCompleted(), "Confirmed batch should refresh scores");
    final var submittedEngine=e;final var usedPlan=plan;
    fails(()->submit(submittedEngine,usedPlan.getId()),"预览");check(s.posts.size()==2,"preview replay submitted again");
    System.out.println("PASS evaluation: read-only preview, fresh CSRF, configured ratings, sequential POST, server status, no replay");

    Server sessionServer=new Server();int[] recoveries={0};
    var sessionEngine=new TeachingEvaluationEngine(sessionServer,new Journal(),()->{
      recoveries[0]++;sessionServer.loginRequired=false;return Unit.INSTANCE;
    },()->session[0],()->clock[0]);
    check(scan(sessionEngine).getCourses().size()==2&&recoveries[0]==0&&sessionServer.listReads==1,"valid evaluation session must bypass timetable authentication check");
    sessionServer.loginRequired=true;
    check(scan(sessionEngine).getCourses().size()==2&&recoveries[0]==1&&sessionServer.listReads==3,"explicit login page must recover once and retry list");
    System.out.println("PASS evaluation: valid session starts directly at the list, explicit expiry recovers once");

    s=new Server();j=new Journal();e=engine(s,j,session,clock);plan=scan(e);
    s.remainingStatusReads.put(1,3);
    out=submit(e,plan.getId());
    check(s.posts.equals(List.of(1,2))&&!out.getStopped()&&j.unknown.isEmpty(),"Delayed school status must be reconciled without repeating a completed course");
    check(out.getItems().stream().allMatch(i->i.getState().equals("success")),"Explicit yes status must confirm each course");
    System.out.println("PASS evaluation: delayed status after legacy verification window, 98/yes/yes listing, one POST per course");
    s=new Server();j=new Journal();e=engine(s,j,session,clock);plan=scan(e);s.done.add(1);out=submit(e,plan.getId());check(s.posts.equals(List.of(2))&&out.getItems().get(0).getState().equals("skipped"),"completed elsewhere must skip");
    System.out.println("PASS evaluation: fresh completed status skips an already evaluated course");
    s=new Server();j=new Journal();e=engine(s,j,session,clock);plan=scan(e);s.failFirstAttempt.add(1);
    List<String> stages=new ArrayList<>();
    out=e.submit(plan.getId(),p->{stages.add(p.getStage());return Unit.INSTANCE;});
    check(s.posts.equals(List.of(1,2,1))&&out.getItems().stream().allMatch(i->i.getState().equals("success")),"Finish the first round before retrying only the explicitly pending course");
    check(out.getAllCompleted(), "Successful retry should refresh scores after the final check");
    check(stages.indexOf("正在重新读取完整评教列表")>stages.lastIndexOf("正在提交评价")&&stages.indexOf("正在补交评价")>stages.indexOf("正在重新读取完整评教列表"),"Read all course statuses between rounds");
    System.out.println("PASS evaluation: full reread between rounds and one retry for explicitly pending course");

    s=new Server();j=new Journal();e=engine(s,j,session,clock);plan=scan(e);s.timeout=true;out=submit(e,plan.getId());
    check(s.posts.equals(List.of(1,2,1,2))&&!out.getStopped()&&out.getItems().stream().allMatch(i->i.getState().equals("uncertain"))&&j.unknown.size()==2,"Repeated failure must report unresolved courses without a third round");
    check(!out.getAllCompleted(), "Unconfirmed batch must not trigger score refresh");
    check(out.getNotices().stream().anyMatch(message->message.contains("仍有 2 门")),"Final summary must report remaining courses");
    var next=scan(engine(s,j,session,clock));check(next.getCourses().isEmpty()&&!next.getNotices().isEmpty(),"A separate batch must retain prior uncertain exclusions");
    s=new Server();j=new Journal();e=engine(s,j,session,clock);plan=scan(e);s.unchanged=true;s.unknownStatus=true;out=submit(e,plan.getId());
    check(s.posts.equals(List.of(1,2))&&j.unknown.size()==2,"Absent status must not be treated as an explicit pending row");
    System.out.println("PASS evaluation: timeout and missing status remain uncertain without unbounded retries");
    s=new Server();j=new Journal();e=engine(s,j,session,clock);plan=scan(e);s.changed=true;out=submit(e,plan.getId());check(s.posts.isEmpty()&&out.getItems().stream().allMatch(i->i.getState().equals("failed")),"changed form must not POST");
    s=new Server();j=new Journal();e=engine(s,j,session,clock);plan=scan(e);s.changedTarget=true;out=submit(e,plan.getId());check(s.posts.isEmpty()&&out.getItems().stream().allMatch(i->i.getState().equals("failed")),"changed action course must not POST");
    s=new Server();j=new Journal();e=engine(s,j,session,clock);plan=scan(e);j.failWrite=true;out=submit(e,plan.getId());check(s.posts.isEmpty(),"journal failure must prevent POST");
    s=new Server();j=new Journal();final var cancelEngine=engine(s,j,session,clock);plan=scan(cancelEngine);s.onPost=cancelEngine::cancel;out=submit(cancelEngine,plan.getId());check(s.posts.equals(List.of(1))&&out.getStopped(),"cancel should finish current result, stop later POSTs");
    s=new Server();j=new Journal();final var bound=engine(s,j,session,clock);final var boundPlan=scan(bound);session[0]="changed";fails(()->submit(bound,boundPlan.getId()),"会话");check(s.posts.isEmpty(),"account/session change must prevent POST");session[0]="one";
    final var expired=engine(new Server(),new Journal(),session,clock);final var expiredPlan=scan(expired);clock[0]+=600001;fails(()->submit(expired,expiredPlan.getId()),"过期");
    System.out.println("PASS evaluation: changed form, durable journal failure, cancellation, session change and expired preview");
  }
}
