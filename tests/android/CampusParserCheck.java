import com.classsche.mobile.*;
import org.jsoup.Jsoup;
import java.nio.file.*;
import java.util.*;

public class CampusParserCheck {
  static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
  static void rejected(Runnable action) { try { action.run(); throw new AssertionError("Malformed input accepted"); } catch (IllegalArgumentException | IllegalStateException expected) {} }
  public static void main(String[] args) throws Exception {
    String batches="<table id='tbKxkc'><tr><th>学年学期 选课类别 选课阶段 选课开始时间 选课结束时间 操作</th></tr></table>";
    var entry=EnrollmentEntry.INSTANCE;
    check(entry.parse(Jsoup.parse(batches+"<script>var xkkcData = new Array(); init();</script>")).isEmpty(),"empty batch list");
    var sample=entry.parse(Jsoup.parse(batches+"<script>var xkkcData = new Array(); xkkcData.push(['2026-2027-2','示例','测试','','开始','结束','a','b','c']);</script>"));
    check(sample.size()==1&&sample.get(0).getLabel().equals("示例"),"batch labels");
    String row="var tmpKc=Array(); tmpKc[0]='2026-2027-2'; tmpKc[1]='选修课'; tmpKc[2]='一选'; tmpKc[3]='必修课';\n"
      +"tmpKc[4]='开始'; tmpKc[5]='结束'; tmpKc[6]='key1'; tmpKc[7]='key2'; tmpKc[8]='key3'; xkkcData[0]=tmpKc;";
    var terms=entry.parse(Jsoup.parse(batches+"<script>"+row+"\n"+row.replace("必修课","辅修选课")
      .replace("key1","a&b").replace("xkkcData[0]","xkkcData[1]")+"</script>"));
    check(terms.size()==2&&terms.get(0).getLabel().equals("必修课")&&terms.get(1).getLabel().equals("辅修选课"),"specific batch labels");
    check(terms.get(0).detailUrl().startsWith("https://bkjw.njust.edu.cn/njlgdx/xk/getXkInfo?")&&terms.get(1).detailUrl()==null,"fixed detail route");
    rejected(()->entry.parse(Jsoup.parse(batches+"<script>"+row.replace("tmpKc[1]='选修课';","")+"</script>")));
    String tables="<table id='tbKxkc'><tr><th>操作 课程名称 周次 时间 地点</th></tr></table>"
      +"<table id='tbYxkc'><tr><th>课程名称</th></tr></table>";
    String script="<script>tmpKc[1]='测试课程'; tmpKc[7]='甲'; tmpKc[8]='1-5'; tmpKc[9]='星期一(01-03小节)';"
      +"tmpKc[10]='A'; tmpKc[12]='DEMO0001'; tmpKc[24]=2; xkkcData[0]=tmpKc;\n"
      +"tmpKc[1]='示例'; tmpKc[5]='1-5<br />6-8'; tmpKc[6]='星期一(01-03小节)<br />星期四(06-07小节)';"
      +"tmpKc[9]='B'; tmpKc[10]='乙'; tmpKc[22]='DEMO0002'; yxkcData[0]=tmpKc;</script>";
    var detail=entry.courses(Jsoup.parse(tables+script));
    var offered=detail.getAvailable().get(0);
    var watch=EnrollmentWatchPolicy.INSTANCE;
    {
      long from=watch.timestamp("2027-01-05T09:30"),end=watch.timestamp("2027-01-08T16:00");
      check(from==java.time.Instant.parse("2027-01-05T01:30:00Z").toEpochMilli(),"use Beijing clock");
      var batch=new EnrollmentEntry.Batch("term","选修课","二选","2027-01-05 09:30","2027-01-08 16:00",List.of("a","b","c"));
      check(watch.openBatch(List.of(batch),"term","选修课",from,end,from)==batch,"start included");
      check(watch.openBatch(List.of(batch,batch),"term","选修课",from,end,from)==null,"reject ambiguous batch");
      check(watch.openBatch(List.of(batch),"other","选修课",from,end,from)==null,"reject different term");
      check(watch.openBatch(List.of(batch),"term","选修课",from+100,end,from)==null,"respect custom start");
      check(watch.openBatch(List.of(batch),"term","选修课",from,end-100,end-100)==null,"exclude custom end");
      check(watch.openBatch(List.of(batch),"term","选修课",from,end+100,end)==null,"exclude official end");
      check(watch.nextDelay(from,end,0,from-3600000,900000)==3600000,"sleep until start");
      check(watch.nextDelay(from,end,end-60000,end-60000,900000)==60000,"wake at expiry");
    }
    check(watch.failureReason(new CampusLoginRequired("login")).contains("验证"),"pause on login challenge");
    check(watch.failureReason(new java.net.SocketTimeoutException()).contains("超时"),"pause on timeout");
    String seatHeader=tables.replace("时间 地点","时间 地点 余量");
    String seatScript=script.replace("tmpKc[7]='甲'", "tmpKc[4]='1.5';tmpKc[5]='2';tmpKc[11]='sectionA';tmpKc[7]='甲'")
      .replace("tmpKc[1]='示例'", "tmpKc[1]='示例';tmpKc[4]='2.0'");
    var seatData=entry.courses(Jsoup.parse(seatHeader+seatScript));
    var firstSeat=seatData.getAvailable().get(0);
    String branch="if(\"0\"==\"0\"){\n tmpKc[5] = 60;\n}else{\n tmpKc[5]=\"0\";\n}\n";
    String withBranch=seatHeader+seatScript.replace("tmpKc[5]='2';","\n"+branch);
    check(entry.courses(Jsoup.parse(withBranch)).getAvailable().get(0).getSeats()==60,"take active seat branch only");
    check(entry.courses(Jsoup.parse(withBranch.replace("==","!="))).getAvailable().get(0).getSeats()==0,"respect the other branch");
    {
      for(long duration: new long[]{900000L,3600000L,432000000L}){
        boolean earlier=false,later=false;
        for(int i=0;i<500;i++){
          long next=IntervalJitter.INSTANCE.next(duration);
          check(next>=duration*4/5 && next<=duration*6/5,"jitter bounds");
          earlier|=next<duration;later|=next>duration;
        }
        check(earlier&&later,"random delay each run");
      }
      var prompts=EnrollmentAutomation.Companion;
      check(prompts.ordinaryConfirmation("确定要退选该课程吗？",true),"ordinary drop");
      check(prompts.ordinaryConfirmation("是否确认选课？",false),"ordinary pick");
      check(prompts.ordinaryConfirmation("您是否确定选中该课程！",false),"official selection prompt");
      check(prompts.ordinaryConfirmation("您是否确定退选该课程！",true),"official withdrawal prompt");
      check(!prompts.ordinaryConfirmation("您是否确定申请间听这门课程？",false),"alternate attendance needs manual choice");
      check(!prompts.ordinaryConfirmation("是否确认退课？",false)&&!prompts.ordinaryConfirmation("是否退课并重新分配？",true),"reject wrong/unknown prompts");
      var oldClass=seatData.getSelected().get(0);
      String term="2026-2027-2",oldKey=watch.sectionKey(term,oldClass),pickKey=watch.sectionKey(term,firstSeat);
      var emptySeat=entry.courses(Jsoup.parse(seatHeader+seatScript.replace("sectionA","sectionB").replace("tmpKc[5]='2'","tmpKc[5]='0'"))).getAvailable().get(0);
      var seats=List.of(emptySeat,firstSeat);
      var initial=new EnrollmentEntry.Courses(seats,List.of(oldClass));
      var dropped=new EnrollmentEntry.Courses(seats,List.of());
      var picked=new EnrollmentEntry.Courses(seats,List.of(firstSeat));
      var swap=new EnrollmentAutomation(term,List.of(watch.sectionKey(term,emptySeat),pickKey),oldKey,2);
      class MockSchool implements EnrollmentAutomation.School {
        List<String> calls=new ArrayList<>();
        Queue<EnrollmentEntry.Courses> pages=new ArrayDeque<>();
        boolean ok=true;
        MockSchool(EnrollmentEntry.Courses... sequence){pages.addAll(Arrays.asList(sequence));}
        public EnrollmentEntry.Courses read(){return pages.remove();}
        public boolean click(EnrollmentEntry.Courses snapshot, EnrollmentEntry.Offering row,boolean drop,EnrollmentEntry.Offering target){
          calls.add((drop?"drop:":"pick:")+row.getCode());return ok;
        }
      }
      MockSchool mock=new MockSchool(initial,dropped,picked);
      check(swap.run(mock).getState().equals("done")&&mock.calls.equals(List.of("drop:DEMO0002","pick:DEMO0001")),"skip full, replace, verify");
      mock=new MockSchool(initial,initial);
      check(swap.run(mock).getState().equals("paused")&&mock.calls.size()==1,"failed drop stops");
      mock=new MockSchool(initial,new EnrollmentEntry.Courses(List.of(emptySeat),List.of()));
      check(swap.run(mock).getReason().contains("原课已退")&&mock.calls.size()==1,"vacancy lost after drop");
      mock=new MockSchool(initial,dropped,dropped);
      check(swap.run(mock).getState().equals("paused")&&mock.calls.size()==2,"never replay unverified click");
      mock=new MockSchool(initial,dropped);mock.ok=false;
      check(swap.run(mock).getState().equals("paused")&&mock.calls.size()==1,"unknown prompt stops");
      mock=new MockSchool(dropped);
      check(swap.run(mock).getState().equals("paused")&&mock.calls.isEmpty(),"source missing");
      mock=new MockSchool(picked);
      check(swap.run(mock).getState().equals("done")&&mock.calls.isEmpty(),"already selected");
      mock=new MockSchool(new EnrollmentEntry.Courses(List.of(emptySeat),List.of(oldClass)));
      check(swap.run(mock).getState().equals("waiting")&&mock.calls.isEmpty(),"never drop for zero seats");
      var direct=new EnrollmentAutomation(term,List.of(pickKey),null,2);
      mock=new MockSchool(dropped,picked);
      check(direct.run(mock).getState().equals("done")&&mock.calls.equals(List.of("pick:DEMO0001")),"direct auto pick");
      mock=new MockSchool(initial);
      check(direct.run(mock).getState().equals("waiting")&&mock.calls.isEmpty(),"retained course conflict");
      var sameCode=entry.courses(Jsoup.parse(seatHeader+seatScript.replace("DEMO0002","DEMO0001").replace("tmpKc[1]='示例'","tmpKc[0]='old';tmpKc[1]='测试课程'")));
      var samePlan=new EnrollmentAutomation(term,List.of(pickKey),watch.sectionKey(term,sameCode.getSelected().get(0)),2);
      mock=new MockSchool(sameCode,dropped,picked);
      check(samePlan.run(mock).getState().equals("done")&&mock.calls.equals(List.of("drop:DEMO0001","pick:DEMO0001")),"swap two sections of one course");
      var overLimit=new EnrollmentAutomation(term,List.of(pickKey),oldKey,1);
      mock=new MockSchool(initial);
      check(overLimit.run(mock).getState().equals("waiting")&&mock.calls.isEmpty(),"no drop when replacement exceeds credit cap");
      mock=new MockSchool(initial);
      check(swap.run(mock).getState().equals("paused")&&mock.calls.size()==1,"read failure after drop never replays a click");
      rejected(()->new EnrollmentAutomation(term,List.of(pickKey),pickKey,0));
      System.out.println("PASS enrollment: direct pick, replacement, no replay, unknown dialogs, credit cap and interval jitter");
    }
    check(firstSeat.getSeats()==2&&seatData.getSelected().get(0).getSeats()==null,"only available rows carry seats");
    check(entry.courses(Jsoup.parse(tables+seatScript)).getAvailable().get(0).getSeats()==null,"do not infer an unidentified column");
    check(watch.assess(offered,"DEMO0001",detail,0,false).getState().equals("paused"),"unknown seats");
    check(watch.assess(firstSeat,"DEMO0001",seatData,0,false).getReason().contains("冲突"),"overlapping weeks and periods");
    var eligible=entry.courses(Jsoup.parse(seatHeader+seatScript.replace("tmpKc[8]='1-5'","tmpKc[8]='6-7'")));
    var alternative=eligible.getAvailable().get(0);
    check(watch.assess(alternative,"DEMO0001",eligible,3.5,false).getState().equals("ready"),"disjoint weeks; at credit limit");
    check(watch.assess(alternative,"DEMO0001",eligible,3,false).getReason().contains("上限"),"over credit limit");
    check(watch.assess(alternative,"DEMO0001",eligible,0,true).getState().equals("waiting"),"higher priority available");
    check(watch.assess(null,"DEMO0002",eligible,0,false).getState().equals("done"),"existing course suppresses alternatives");
    check(watch.assess(null,"DEMO0001",eligible,0,false).getState().equals("paused"),"missing section");
    var zero=entry.courses(Jsoup.parse(seatHeader+seatScript.replace("tmpKc[5]='2'","tmpKc[5]='0'").replace("01-03小节)';","04-05小节)';")));
    check(watch.assess(zero.getAvailable().get(0),"DEMO0001",zero,0,false).getReason().contains("暂无余量"),"zero seats; disjoint periods");
    check(watch.timestamp("2027-01-04 11:00")==java.time.Instant.parse("2027-01-04T03:00:00Z").toEpochMilli(),"Beijing batch deadline");
    check(watch.timestamp("未定")==null,"unknown deadline");
    check(offered.getCode().equals("DEMO0001")&&offered.getSequence().equals("2")&&offered.getTeacher().equals("甲"),"available record fields");
    var meetings=detail.getSelected().get(0).getMeetings();
    var orphan=detail.getSelected().get(0);
    check(detail.counterpart(orphan)==null&&detail.section(orphan,true)==orphan,"preserve selected record without an available row");
    var offline=entry.courses(Jsoup.parse(tables+script.replace("tmpKc[1]='示例'","tmpKc[0]='selected-id';tmpKc[1]='示例'")));
    check(offline.section(offline.getSelected().get(0),true).getSchoolId().equals("selected-id"),"use selected id for a missing left row");
    var dir=Files.createTempDirectory("enrollment-preview");
    var cache=new EnrollmentPreviewCache(dir.toFile(),"test-account");
    try{
      String term="2026-2027-2", data="[\n{\"courseName\":\"测试\"}\n]";
      check(cache.read("")==null,"empty cache");
      cache.save(term,data);
      var reopened=new EnrollmentPreviewCache(dir.toFile(),"test-account");
      check(reopened.read("").getData().equals(data),"offline preview survives reopening");
      cache.save(term,"[]");
      cache.save(term,"");
      cache.save(term,"["+" ".repeat(150000)+"]");
      check(cache.read(term).getData().equals(data),"empty queries preserve the previous timetable");
      check(cache.read("2025-2026-1")==null,"no cross-term preview");
      check(new EnrollmentPreviewCache(dir.toFile(),"other").read("")==null,"no cross-account preview");
      cache.save(term,data.replace("测试","新版"));
      check(reopened.read(term).getData().contains("新版"),"fresh preview replaces prior data");
    }finally{cache.clear();Files.delete(dir);}
    var repeat=entry.courses(Jsoup.parse(tables+script.replace("DEMO0002","DEMO0001")));
    check(repeat.repeated(repeat.getAvailable().get(0))&&repeat.counterpart(repeat.getSelected().get(0))==null,"same code but different section");
    var same=entry.courses(Jsoup.parse(tables+script.replace("DEMO0002","DEMO0001").replace("示例","测试课程")
      .replace("乙","甲").replace("='B'","='A'").replace("<br />6-8","").replace("<br />星期四(06-07小节)","")));
    check(same.counterpart(same.getSelected().get(0))==same.getAvailable().get(0),"exact section found");
    check(meetings.size()==2&&meetings.get(0).getWeeks().equals("1-5周")&&meetings.get(1).getWeeks().equals("6-8周"),"split meeting weeks");
    var second=meetings.get(1);
    check(second.getWeekday().equals("星期四")&&second.getPeriods().equals("6-7节")&&second.getClassroom().equals("B")
      &&second.getCourseCode().equals("DEMO0002")&&second.getTeacher().equals("乙"),"selected record fields");
    check(entry.courses(Jsoup.parse(tables+script.replace("06-07","06-18"))).getSelected().get(0).getMeetings().size()==1,"skip invalid time");
    rejected(()->entry.courses(Jsoup.parse(script)));
    rejected(()->entry.parse(Jsoup.parse(batches)));
    rejected(()->entry.parse(Jsoup.parse("<input type=password>")));
    var version=ReleaseVersion.INSTANCE;
    check(version.extract("周三课表 v1.1.0-alpha.1").equals("1.1.0-alpha.1"),"Keep preview suffix");
    check(version.compare("1.1.0-alpha.2","1.1.0-alpha.10")<0,"Numeric alpha counter");
    check(version.compare("1.1.0-alpha.10","1.1.0-beta.1")<0,"Alpha before beta");
    check(version.compare("1.1.0-rc.1","1.1.0")<0,"Preview upgrades to stable");
    check(version.compare("1.0.15","1.1.0-alpha.1")<0,"Core version wins");
    var parser = CampusDataParser.INSTANCE;
    check(LocalScheduleStore.INSTANCE.parseWeeks("1，3,5-8周").equals(List.of(1,3,5,6,7,8)), "Schedule weeks");
    check(LocalScheduleStore.INSTANCE.formatWeeks(List.of(1,2,3,5,7,8)).equals("1-3,5,7-8"), "Compact consecutive weeks");
    check(LocalScheduleStore.INSTANCE.formatWeeks(List.of(3,1,2,2)).equals("1-3"), "Compact sorted unique weeks");
    check(LocalScheduleStore.INSTANCE.formatWeeks(List.of()).isEmpty(), "Empty week formatting");
    LocalScheduleStore.INSTANCE.validateTime("10:20", "13:10");
    rejected(() -> LocalScheduleStore.INSTANCE.validateTime("13:10", "10:20"));
    rejected(() -> LocalScheduleStore.INSTANCE.parseWeeks("2-1"));
    rejected(() -> LocalScheduleStore.INSTANCE.parseWeeks("0,31"));
    rejected(() -> LocalScheduleStore.INSTANCE.parseWeeks("1-x"));
    System.out.println("PASS local schedule custom times and week validation");

    var rooms = parser.rooms(Jsoup.parse("<table id=dataList><tr><th></th><th colspan=2>星期一</th></tr><tr><td>节次</td><td tdvalue=010203>1</td><td tdvalue=0405>2</td></tr><tr jsbh=1><td>Ⅳ-A101(60/30)</td><td></td><td></td></tr><tr jsbh=2><td>Ⅳ-A102(60/30)</td><td>L</td><td></td></tr><tr><td>符号说明：L上课</td></tr></table>"));
    check(rooms.size()==2 && rooms.get(0).getFree() && !rooms.get(1).getFree(),"Room occupancy");
    rejected(() -> parser.rooms(Jsoup.parse("<h1>网站错误</h1>")));
    var onlyOne = new CampusRoom("1","Ⅳ-A101","60",true);
    var onlyTwo = new CampusRoom("2","Ⅳ-A102","60",true);
    check(parser.intersectFreeRooms(List.of(rooms,List.of(onlyOne,onlyTwo))).size()==1,"Intersection must exclude occupied rooms");
    check(parser.intersectFreeRooms(List.of(List.of(onlyOne),List.of(onlyTwo))).isEmpty(),"Disjoint intervals have no shared room");
    check(parser.intersectFreeRooms(List.of(List.of(onlyOne),List.of())).isEmpty(),"One empty interval makes intersection empty");
    check(parser.intersectFreeRooms(List.of(List.of(onlyOne,onlyOne),List.of(onlyOne))).size()==1,"Intersection removes duplicate room IDs");
    System.out.println("PASS all selected classroom intervals must be free; occupied, empty, duplicate cases verified");
    check(parser.books(Jsoup.parse("本馆没有您要检索的图书")).isEmpty(),"No books");
    rejected(() -> parser.bookTotal(Jsoup.parse("服务器故障")));
    check(parser.loans(Jsoup.parse("<a href=logout.php>注销</a>当前借阅 您的该项记录为空！<input name=captcha> ")).isEmpty(),"Empty authenticated loans");
    rejected(() -> parser.loans(Jsoup.parse("登录 <input type=password>")));
    String tiles="<a href=logout.php>注销</a><div class=profile>TEST_PRIVATE_PROFILE</div><div class=infobox-container>";
    for(int i=0;i<4;i++)tiles+="<div class=infobox><div class=infobox-data><span class=infobox-data-number>"+i+"</span><div class=infobox-content>模拟状态"+i+"</div></div></div>";
    tiles+="</div><div class=charts>TEST_PRIVATE_HISTORY</div>";
    var status=parser.readerSummary(Jsoup.parse(tiles));
    check(status.size()==4 && status.get(0).getFirst().equals("模拟状态0") && status.get(3).getSecond().equals("3"),"Four status tiles");
    check(status.stream().noneMatch(x->x.toString().contains("PRIVATE")),"Profile and history must not leak into summary");
    check(parser.readerSummary(Jsoup.parse(tiles.replace(">3</span>","></span>"))).get(3).getSecond().equals("—"),"An explicitly empty website value stays unknown, not zero");
    final String validTiles=tiles;
    rejected(()->parser.readerSummary(Jsoup.parse(validTiles.replace("infobox-data-number","unexpected-field"))));
    rejected(()->parser.readerSummary(Jsoup.parse("<input type=password>")));
    rejected(()->parser.readerSummary(Jsoup.parse("<a href=logout.php>注销</a><div class=infobox-container></div>")));
    System.out.println("PASS library four-tile summary excludes profile/history, rejects missing login and incomplete fields");
    var teacher = parser.teacherCourses(Jsoup.parse("<table id=dataList><tr><th>开课时间</th></tr><tr><td>1</td><td>班级</td><td>30</td><td>K1</td><td>测试课程</td><td>张老师</td><td>学院</td><td>1080910</td><td>Ⅳ-A101</td><td>1-8</td><td>单周</td></tr></table>"));
    check(teacher.size()==1 && teacher.get(0).getPeriods().equals("8-10节") && teacher.get(0).getWeeks().equals("1,3,5,7周"),"Teacher time / parity");
    rejected(() -> parser.teacherCourses(Jsoup.parse("<table id=dataList><tr><th>错误页面</th></tr></table>")));
    System.out.println("PASS Android room, library and teacher parsers reject error pages");

    var general = GeneralEducationCatalogParser.INSTANCE;
    String source = "<title>通识教育选修课分类汇总（2022版）</title><div class=wp_articlecontent><table><tr><td>课程号</td><td>课程名</td><td>分类</td></tr><tr><td>00W00184</td><td>药用植物学</td><td>自然科技类</td></tr><tr><td>00W00184</td><td>药用植物学</td><td>人文素养类</td></tr></table></div>";
    var catalogue = general.parse(source);
    check(catalogue.getCourses().size()==2 && catalogue.getCourses().get(0).getCourseCode().equals("00W00184"), "General catalogue leading zero / conflict");
    rejected(() -> general.parse("<script r=m>challenge</script>"));
    rejected(() -> general.parse(source.replace("<td>00W00184</td>", "<td>184</td>")));
    rejected(() -> general.parse(source.replace("<td>分类</td>", "<td>错误列</td>")));
    System.out.println("PASS Android general catalogue rejects challenges and malformed rows");

    if(args.length>=2) {
      var courses = parser.publicCourses(Jsoup.parse(Files.readString(Path.of(args[0]))));
      var teachers = parser.teacherCourses(Jsoup.parse(Files.readString(Path.of(args[1]))));
      check(!courses.isEmpty() && courses.stream().allMatch(c -> !c.getTeacher().isBlank() && !c.getClassroom().isBlank()),"Actual course structure");
      check(teachers.size()==4,"Actual teacher timetable");
      System.out.println("PASS saved school course and teacher HTML ("+courses.size()+" / "+teachers.size()+")");
    }
    if(args.length>=3) {
      var actual = general.parse(Files.readString(Path.of(args[2])));
      check(actual.getCourses().size()==742, "Actual general catalogue row count");
      check(actual.getCourses().stream().filter(c -> c.getCourseCode().equals("00W00184")).count()==2, "Actual conflicting rows");
      System.out.println("PASS actual general catalogue 742 rows with conflicts retained");
    }
  }
}
