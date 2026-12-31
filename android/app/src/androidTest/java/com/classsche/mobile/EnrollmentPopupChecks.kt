package com.classsche.mobile

import android.app.Instrumentation
import android.os.SystemClock
import android.webkit.WebView
import androidx.appcompat.app.AlertDialog
import java.util.concurrent.atomic.AtomicReference

/** Android WebView, native confirm, and a fake $.post. Network loads are disabled before any page is shown. */
internal class EnrollmentPopupChecks(
  private val test: Instrumentation, private val activity: CampusToolsActivity, private val report: (String) -> Unit
) {
  private val batch = EnrollmentEntry.Batch("term","模拟","一选","","",listOf("a","b","c"))
  private val target = EnrollmentEntry.Offering("测试课","DEMO","","教师","1","","","","","",emptyList(),"demo",1)
  private val original = EnrollmentEntry.Offering("原课","OLD","","教师","1","","","","","",emptyList(),"old",0)
  private val courses = EnrollmentEntry.Courses(listOf(target), listOf(original))
  private val last = AtomicReference("")
  private val handler = android.os.Handler(android.os.Looper.getMainLooper())
  private var delay = 100
  private var view: WebView? = null

  private fun fake(v: WebView, url: String) {
    v.settings.blockNetworkLoads = true
    view = v
    last.set("")
    val html = """
      <html><head><title>waiting</title></head><body>
      <table id="tbKxkc"><tr><td>DEMO</td><td><button onclick="funXk(this,'demo')">选课</button></td></tr></table>
      <table id="tbYxkc"><tr><td>OLD</td><td><button onclick="funTx(this,'old')">退选</button></td></tr></table>
      <script>
      var xkkcData=[{11:'demo',12:'DEMO',5:'1'}],yxkcData=[{0:'old',22:'OLD'}];
      var calls=0, jQuery=window.$={post:function(url,body,ok,type){
        calls++;
        if(!url.startsWith('https://bkjw.njust.edu.cn/njlgdx/xk/process') || type!=='json' || body!=='demo-body'){
          document.title='wrong-url-or-data';return;
        }
        document.title='pending';
        setTimeout(function(){document.title='received-'+calls;ok({msgContent:'操作成功',xkFlag:true,txFlag:true})},$delay);
        return {fail:function(){}};
      }};
      function send(path){$.post('http://bkjw.njust.edu.cn:80/njlgdx/xk/'+path,'demo-body',function(json){alert(json.msgContent)},'json')}
      function funXk(){if(confirm('您是否确定选中该课程！'))send('processXk');else document.title='cancelled'}
      function funTx(){if(confirm('您是否确定退选该课程！'))send('processTx');else document.title='cancelled'}
      </script></body></html>
    """.trimIndent()
    v.loadDataWithBaseURL(url,html,"text/html","UTF-8",url)
    fun observe() {
      if (view !== v) return
      val value = v.title.orEmpty()
      if (value in listOf("waiting","pending","cancelled","wrong-url-or-data") || value.startsWith("received-")) last.set(value)
      if (last.get() in listOf("", "waiting","pending")) handler.postDelayed({observe()},35)
    }
    handler.post { observe() }
  }

  private fun until(name:String, condition:()->Boolean) {
    val until=SystemClock.elapsedRealtime()+12000
    while(SystemClock.elapsedRealtime()<until) {
      if(condition())return
      SystemClock.sleep(90)
    }
    error("$name timed out, fixture state="+last.get())
  }

  fun run() {
    lateinit var review: EnrollmentDialog
    lateinit var dialog: AlertDialog
    test.runOnMainSync {
      review=EnrollmentDialog(activity,CampusDataClient.SchoolAction(batch.detailUrl()!!,target,false),::fake){}
      review.show()
      dialog=EnrollmentDialog::class.java.getDeclaredField("dialog").apply{isAccessible=true}.get(review) as AlertDialog
    }
    try {
      until("app confirmation") {
        var clicked=false
        test.runOnMainSync {
          val positive=dialog.getButton(AlertDialog.BUTTON_POSITIVE)
          if(positive.isEnabled) clicked=positive.performClick()
        }
        clicked
      }
      until("manual response"){last.get() !in listOf("","waiting","pending")}
      report("manual confirmation: "+last.get())
    } finally { test.runOnMainSync { view=null; review.dismiss() } }
    val manual=last.get()
    val window=EnrollmentAutoWindow(activity,CampusDataClient(logger={_,_,_->}),batch,::fake){true}
    delay=5600
    val pick=window.click(courses,target,false,target)
    val picked=last.get()
    report("automatic pick after delayed response: $pick / $picked / "+window.failure)
    delay=200
    val drop=window.click(courses,original,true,target)
    report("automatic drop: $drop / "+last.get()+" / "+window.failure)
    test.runOnMainSync { view=null }
    check(manual=="received-1" && pick && picked=="received-1" && drop && last.get()=="received-1")
  }
}
