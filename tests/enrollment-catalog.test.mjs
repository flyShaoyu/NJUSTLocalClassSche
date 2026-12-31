import test from 'node:test';
import assert from 'node:assert/strict';
import vm from 'node:vm';
import {readFile} from 'node:fs/promises';
import {chromium} from 'playwright';
import {GENERAL_EDUCATION_CATALOG} from '../dist/general-education-catalog.js';
import {ENROLLMENT_CATALOG_LOGIC} from '../dist/enrollment-catalog-ui.js';
import {renderCampusToolsPage} from '../dist/campus-tools-ui.js';

const logic=vm.runInNewContext(ENROLLMENT_CATALOG_LOGIC+';({buildEnrollmentCatalog,filterEnrollmentCatalog})');
test('按实际节次匹配，跨筛选类别须同一排课记录满足条件',()=>{
  const {enrollmentSlots,enrollmentRank}=vm.runInNewContext(ENROLLMENT_CATALOG_LOGIC+';({enrollmentSlots,enrollmentRank})');
  const slots=enrollmentSlots({meetings:[{periods:'02-03节',weekday:'星期二',weeks:'1-5周'},{periods:'8-9节',weekday:'星期三',weeks:'6周'}]});
  const course={slots,categories:[],credits:'2'};
  const rank=options=>enrollmentRank(course,{category:[],credits:['1','2'],day:[],period:[],week:[],...options});
  assert.equal(rank({period:['2-3','8-9']}),2);
  assert.equal(rank({period:['2-3','8-10']}),1);
  assert.equal(rank({period:['1-3']}),-1);
  assert.equal(rank({period:['8-9'],week:['1']}),-1);
});
const clean=value=>JSON.parse(JSON.stringify(value));

test('选课分类目录复用 742 行原表，按课程号去重、保留多分类并支持搜索筛选',()=>{
  const items=logic.buildEnrollmentCatalog(GENERAL_EDUCATION_CATALOG);
  assert.equal(items.length,741);
  const conflict=clean(logic.filterEnrollmentCatalog(items,'00w00184',''));
  assert.equal(conflict.length,1);assert.equal(conflict[0].courseName,'药用植物学');
  assert.equal(conflict[0].categories.length,2);assert.equal(conflict[0].conflict,true);
  assert.equal(logic.filterEnrollmentCatalog(items,'药用','人文素养类').length,1);
  assert.equal(logic.filterEnrollmentCatalog(items,'药用','自然科技类').length,1);
  assert.equal(logic.filterEnrollmentCatalog(items,'','__conflict__').length,1);
  assert.equal(logic.filterEnrollmentCatalog(items,'００００００１１','')[0].courseName,'坦克学');
  assert.equal(logic.filterEnrollmentCatalog(items,'坦克 00000011','自然科技类').length,1);
  assert.equal(logic.filterEnrollmentCatalog(items,'坦克','艺术审美类').length,0);
  assert.equal(logic.filterEnrollmentCatalog(items,'','自然技术类').length,3);
  assert.equal(logic.filterEnrollmentCatalog(items,'','经济社会类（四史）').length,10);
  assert.throws(()=>logic.buildEnrollmentCatalog({courses:[{courseCode:'bad'}]}),/解析错误/);
});

test('课程分类读取成绩页同一份本机更正，保留校方原始分类，不修改原目录',()=>{
  const original=JSON.stringify(GENERAL_EDUCATION_CATALOG);
  const items=logic.buildEnrollmentCatalog(GENERAL_EDUCATION_CATALOG,{'code:00W00184':'我的分类'});
  const result=clean(logic.filterEnrollmentCatalog(items,'药用','我的分类'));
  assert.equal(result.length,1);assert.equal(result[0].conflict,false);assert.equal(result[0].corrected,true);
  assert.deepEqual(result[0].categories,['我的分类']);assert.equal(result[0].officialCategories.length,2);
  assert.equal(JSON.stringify(GENERAL_EDUCATION_CATALOG),original);
});

test('选课入口可打开分类页：搜索、筛选、分页、更正共享、文本安全且不发选课请求',{timeout:30000},async()=>{
  const browser=await chromium.launch({headless:true});
  try{
    const page=await browser.newPage({viewport:{width:393,height:800}});page.setDefaultTimeout(5000);
    const errors=[],schoolRequests=[];page.on('pageerror',error=>errors.push(error.message));
    page.on('request',request=>{if(!request.url().startsWith('https://classsche.local/'))schoolRequests.push(request.url());});
    await page.addInitScript(()=>{
      window.calls=[];window.opened=[];
      window.CampusBridge={request(id,action){window.calls.push(action);setTimeout(()=>window.CampusCallbacks.receive(id,{ok:true,data:{page:new URL(location.href).searchParams.get('tool')||'enrollment',enrollment:{enabled:false,browseEnabled:true}}}),5);},openTool(key){window.opened.push(key);}};
    });
    await page.route('https://classsche.local/**',route=>route.fulfill({body:renderCampusToolsPage(),contentType:'text/html; charset=utf-8'}));
    const open=async tool=>{await page.goto('https://classsche.local/campus-tools/?tool='+tool);await page.evaluate(()=>window.CampusUI.start());};
    await open('toolbox');
    assert.equal(await page.getByRole('button',{name:/选课 \/ 抢课/}).isEnabled(),true);
    await page.getByRole('button',{name:/空闲教室/}).click();
    await page.getByRole('button',{name:/选课 \/ 抢课/}).click();
      await page.getByRole('button',{name:/网络登录/}).click();
      assert.deepEqual(await page.evaluate(()=>window.opened),['rooms','enrollment','network']);
    await open('enrollment');
    await page.locator('.enrollment-course').first().waitFor();
    assert.match(await page.locator('#enrollmentSummary').innerText(),/741/);
    assert.equal(await page.locator('.enrollment-course').count(),30);
    assert.equal(await page.locator('#enrollmentPrevious').isEnabled(),false);
    assert.equal(await page.locator('#enrollmentPageLabel').innerText(),'1 / 25');
    const normal=page.locator('.enrollment-course').first();assert.ok((await normal.boundingBox()).height<100);
    assert.equal(await normal.locator('.enrollment-meta').count(),1);assert.equal(await normal.locator('.enrollment-select').count(),0);assert.equal(await normal.locator('.meta-row').count(),0);
    const first=await page.locator('.enrollment-course h3').first().innerText();
    await page.locator('#enrollmentNext').click();assert.equal(await page.locator('#enrollmentPageLabel').innerText(),'2 / 25');
    assert.notEqual(await page.locator('.enrollment-course h3').first().innerText(),first);
    await page.locator('#enrollmentKeyword').fill('００００００１１');
    assert.equal(await page.locator('.enrollment-course h3').innerText(),'坦克学');
    await page.locator('#enrollmentCategory').selectOption('艺术审美类');assert.equal(await page.locator('.enrollment-course').count(),0);
    await page.locator('#clearEnrollment').click();assert.equal(await page.locator('.enrollment-course').count(),30);
    await page.locator('#enrollmentCategory').selectOption('经济社会类（四史）');assert.equal(await page.locator('.enrollment-course').count(),10);
    await page.locator('#enrollmentCategory').selectOption('__conflict__');assert.match(await page.locator('#enrollmentResults').innerText(),/药用植物学[\s\S]*人文素养类[\s\S]*自然科技类|药用植物学[\s\S]*自然科技类[\s\S]*人文素养类/);
    assert.equal(await page.locator('.enrollment-course .enrollment-select:enabled').count(),0);
    await page.locator('#clearEnrollment').click();
    assert.equal(await page.locator('#root > :first-child').getAttribute('id'),'enrollmentSearch');
    await page.locator('#enrollmentNext').click();
    const code=await page.locator('[data-star-course]').first().getAttribute('data-star-course');
    await page.locator('[data-star-course]').first().click();
    assert.equal(await page.locator('[data-star-course]').first().getAttribute('data-star-course'),code);
    await open('enrollment');
    assert.equal(await page.locator('[data-star-course]').first().getAttribute('aria-pressed'),'true');
    await page.locator('[data-star-course]').first().click();
    assert.equal(await page.locator('.enrollment-course h3').first().innerText(),first);
    await page.evaluate(()=>localStorage.setItem('classsche.general-education.categories.v1',JSON.stringify({'code:00000011':'本机类别'})));
    await open('enrollment');await page.locator('#enrollmentCategory').selectOption('本机类别');
    assert.match(await page.locator('#enrollmentResults').innerText(),/坦克学[\s\S]*本机分类更正/);
    await page.evaluate(()=>{generalCatalog={categories:['艺术审美类'],courses:[{courseCode:'00000001',courseName:'<img src=x onerror=alert(1)>',category:'艺术审美类'}]};showEnrollment();});
    assert.equal(await page.locator('img').count(),0);assert.match(await page.locator('.enrollment-course h3').innerText(),/<img/);
    assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),true);
    assert.deepEqual(await page.evaluate(()=>window.calls),['bootstrap']);
    await page.evaluate(()=>{
      meta.enrollment.readOnlyEntry=true;
      window.CampusBridge.request=(id,action)=>{
        window.calls.push(action);
        const batches=['测试一','测试二'].map(label=>({term:'2026-2027-2',label,phase:'测试阶段',start:'',end:''}));
        setTimeout(()=>window.CampusCallbacks.receive(id,{ok:true,data:{batches}}),1);
      };
      showEnrollment();
    });
    await page.locator('#readEntry').click();
    await page.locator('#batchDetail .summary').waitFor();
    await page.locator('#batch').selectOption('1');
    assert.equal(await page.locator('#batch option:checked').innerText(),'测试二');
    assert.equal(await page.locator('#batchDetail h3').count(),0);
    assert.equal(await page.locator('#catalog').isVisible(),false);
    await page.locator('#batch').selectOption('');
    assert.equal(await page.locator('#catalog').isVisible(),true);
    assert.deepEqual(await page.evaluate(()=>window.calls),['bootstrap','enrollment.batches']);
    await page.evaluate(()=>{
      window.calls=[];meta.enrollment.manualActions=true;
      window.CampusBridge.reviewSection=(...params)=>window.review=params;
      window.CampusBridge.request=(id,action,raw)=>{
        const {index}=JSON.parse(raw);
        window.calls.push([action,index??null]);
        const batches=['必修课','通识教育选修课'].map(label=>({term:'2026-2027-2',label,phase:'一选',canRead:true,start:'开始',end:'结束'}));
        const course={sectionKey:'a',credits:'2.0',canAct:true,courseCode:'00000001',courseName:'课程甲',teacher:'老师甲',times:'星期三(01-02小节)',meetings:[{weeks:'1-5周',weekday:'星期三',periods:'1-2节',classroom:'A101'}]};
        const available=[{...course,sectionKey:'c',repeated:true,courseName:'重复课'},course,{...course,sectionKey:'b',teacher:'老师乙',meetings:[...course.meetings,{weeks:'6-9周',weekday:'星期四',periods:'4-5节'}]}];
        const data=index===1?{available:[],selected:[{...course,times:'待定',meetings:[],canAct:true}]}:{batches,available,selected:[course]};
        setTimeout(()=>window.CampusCallbacks.receive(id,{ok:true,data}),1);
      };
      showEnrollment();
    });
    await page.locator('#readEntry').click();
    await page.locator('#filterToggle').waitFor();
    assert.equal(await page.locator('.enrollment-course').count(),3);
    assert.equal(await page.locator('.repeat-divider + article.repeated').count(),1);
    assert.equal(await page.locator('#previewCourses').count(),0);
    assert.equal(await page.locator('#batch option:checked').innerText(),'必修课');
    await page.locator('#filterToggle').click();
    const chip=(field,id)=>page.locator('[data-field="'+field+'"][data-choice="'+id+'"]');
    await chip('period','1-2').click();
    assert.equal(await page.locator('.enrollment-course').count(),3);
    await chip('period','4-5').click();
    assert.equal(await page.locator('.enrollment-course').count(),3);
    assert.match(await page.locator('.batch-times').first().innerText(),/老师乙/);
    await chip('week',1).click();
    assert.equal(await page.locator('.enrollment-course').count(),3);
    await chip('week',6).click();
    assert.equal(await page.locator('.enrollment-course').count(),3);
    assert.match(await page.locator('.batch-times').first().innerText(),/老师乙/);
    await chip('period','4-5').click();
    await chip('week',1).click();
    assert.equal(await page.locator('.enrollment-course').count(),0);
    await page.locator('#filterReset').click();
    assert.match(await page.locator('.batch-times').first().innerText(),/1-5周 星期三 1-2节 A101/);
    assert.equal(await page.locator('.enrollment-select').count(),0);
    await page.locator('#enrollmentKeyword').fill('老师乙');
    await page.locator('[data-star-course]').click();
    await page.locator('#enrollmentKeyword').fill('');
    assert.equal(await page.locator('.star.on').count(),1);
    assert.equal(await page.locator('.star').first().getAttribute('data-star-course'),'section:b');
    await page.locator('.section-action').first().click();
    assert.deepEqual(await page.evaluate(()=>window.review),[0,false,2,'b']);
    await page.locator('[data-group=selected]').click();
    assert.equal(await page.locator('.enrollment-course h3').innerText(),'课程甲');
    await page.locator('.section-action.drop').click();
    assert.deepEqual(await page.evaluate(()=>window.review),[0,true,0,'a']);
    await page.evaluate(()=>window.previewEnrollment());
    await page.locator('#batch').selectOption('1');
    await page.locator('.section-action.drop').waitFor();
    assert.equal(await page.locator('.section-action.drop').count(),1);
    await page.locator('.section-action.drop').click();
    assert.deepEqual(await page.evaluate(()=>window.review),[1,true,0,'a']);
    assert.equal(await page.locator('.filter-line strong').first().textContent(),'类别');
    assert.match(await page.locator('#enrollmentResults').innerText(),/待定/);
    await page.locator('[data-group=available]').click();
    assert.match(await page.locator('#enrollmentResults').innerText(),/该批次未返回可选记录/);
    assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),true);
    await page.locator('#batch').selectOption('');
    assert.equal(await page.locator('.enrollment-select,.section-action').count(),0);
    await page.evaluate(()=>window.previewEnrollment());
    assert.deepEqual(await page.evaluate(()=>window.calls),[['enrollment.batches',null],['enrollment.courses',0],['enrollment.preview',0],['enrollment.courses',1],['enrollment.preview',-1]]);
    await page.locator('#batch').selectOption('1');
    await page.locator('.section-action.drop').waitFor();
    await page.evaluate(()=>showEnrollment());
    await page.locator('.section-action.drop').waitFor();
    assert.equal(await page.locator('#batch').inputValue(),'1');
    await page.locator('#batch').selectOption('0');
    await page.locator('.section-action').first().waitFor();
    assert.equal(await page.locator('.star.on').count(),1);
    await page.evaluate(()=>window.refreshEnrollment(0,false,'a'));
    await page.locator('#batchDetail [role=status]').waitFor();
    assert.match(await page.locator('#batchDetail [role=status]').innerText(),/已有该教学班/);
    assert.deepEqual(await page.evaluate(()=>window.calls.at(-1)),['enrollment.courses',0]);
    await page.locator('[data-group=selected]').click();
    await page.evaluate(()=>window.refreshEnrollment(0,true,'a'));
    await page.locator('#batchDetail [role=status]').waitFor();
    assert.match(await page.locator('#batchDetail [role=status]').innerText(),/未确认变更/);
    assert.equal(await page.locator('[data-group=selected]').getAttribute('aria-pressed'),'true');
    // Directory stars follow names only in general education, even if the course code differs.
    await page.evaluate(()=>{
      localStorage.removeItem('classsche.enrollment.lastBatch.v1');
      localStorage.removeItem('classsche.enrollment.stars.v1');
      generalCatalog={categories:['人文'],courses:[{courseCode:'00000033',courseName:'文学（上）',category:'人文'}]};
      window.CampusBridge.request=(id,action)=>{
        const batches=['通识教育选修课','必修课'].map(label=>({term:'2026-2027-2',label,phase:'一选',canRead:true}));
        const available=['first','second','third'].map((sectionKey,i)=>({sectionKey,courseCode:'00000099',
          courseName:i<2?'文学(上)':'文学(下)',canAct:true,times:'待定',meetings:[]}));
        setTimeout(()=>window.CampusCallbacks.receive(id,{ok:true,data:{batches,available,selected:[]}}),1);
      };
      showEnrollment();
    });
    assert.equal(await page.locator('.enrollment-course button').count(),1);
    await page.locator('.star').click();
    await page.locator('#readEntry').click();
    await page.locator('.section-action').first().waitFor();
    assert.equal(await page.locator('.star.on').count(),2);
    await page.locator('[data-star-course="section:first"]').click();
    assert.equal(await page.locator('.star.on').count(),1);
    await page.locator('#batch').selectOption('1');
    await page.locator('.section-action').first().waitFor();
    assert.equal(await page.locator('.star.on').count(),0);
    await page.locator('#batch').selectOption('0');
    await page.locator('.section-action').first().waitFor();
    assert.equal(await page.locator('.star.on').getAttribute('data-star-course'),'section:second');
    await page.locator('[data-star-course="section:third"]').click();
    await page.locator('#batch').selectOption('');
    await page.locator('.star').click();
    await page.locator('#batch').selectOption('0');
    await page.locator('.section-action').first().waitFor();
    assert.equal(await page.locator('.star.on').getAttribute('data-star-course'),'section:third');
    assert.deepEqual(schoolRequests,[]);assert.deepEqual(errors,[]);
  }finally{await browser.close();}
});

test('创建自动换课计划、管理提醒、设置学分上限及通知定位均不立即提交',{timeout:40000},async()=>{
  const browser=await chromium.launch({headless:true});
  try{
    const page=await browser.newPage({viewport:{width:360,height:760}});
    page.setDefaultTimeout(4000);
    const errors=[];
    page.on('pageerror',e=>errors.push(e.message));
    page.on('dialog',d=>d.accept());
    await page.route('**/*',route=>route.request().url()==='https://classsche.local/campus-tools/'
      ?route.fulfill({body:renderCampusToolsPage(),contentType:'text/html; charset=utf-8'}):route.abort());
    await page.addInitScript(()=>{
      Date.now=()=>Date.parse('2027-01-01T09:00:00+08:00');
      window.calls=[];window.actions=0;
      const watch={notify:false,limit:0,items:[],automatic:true};
      const batches=[{watchKey:'w',label:'专业选修课',phase:'一选',term:'2026-2027-2',canRead:true}];
      const available=[0,1,2].map(i=>({courseName:'测试课',courseCode:'CODE',sectionKey:'key'+i,
        teacher:'教师'+i,meetings:[],times:'待定',seats:[0,1,null][i],canAct:true}));
      window.CampusBridge={
        reviewSection(){window.actions++;},
        request(id,action,raw){
          const input=JSON.parse(raw);
          window.calls.push(action);
          let data;
          if(action==='bootstrap')data={page:'enrollment',enrollment:{watch,manualActions:true,readOnlyEntry:true}};
          else if(action==='enrollment.batches')data={batches};
          else if(action==='enrollment.courses')data={available,selected:[{...available[0],courseName:'原课',courseCode:'OLD',sectionKey:'old'}],watch};
          else if(action==='enrollment.watch'){
            const task=watch.items.find(t=>t.id===input.id);
            if(input.op==='auto')window.autoPlan=input;
            if(input.op==='add')watch.items.push({id:input.id,batch:'w',code:'CODE',name:'测试课',label:'专业选修课',state:'waiting'});
            if(input.op==='pause')task.state='paused';
            if(input.op==='resume')task.state='waiting';
            if(input.op==='limit')watch.limit=input.limit;
            if(input.op==='up')watch.items.reverse();
            if(input.op==='remove')watch.items=watch.items.filter(t=>t!==task);
            data=watch;
          }else throw Error(action);
          setTimeout(()=>window.CampusCallbacks.receive(id,{ok:true,data:JSON.parse(JSON.stringify(data))}),1);
        }
      };
    });
    await page.goto('https://classsche.local/campus-tools/');
    await page.evaluate(()=>window.CampusUI.start());
    await page.locator('#readEntry').click();
    await page.locator('.section-action').first().waitFor();
    assert.equal(await page.locator('[data-remind],[data-auto]').count(),0);
    await page.locator('#watchList').click();
    await page.waitForFunction(()=>window.calls.includes('enrollment.watch'));
    assert.equal(await page.locator('#root').isVisible(),false);
    assert.equal(await page.locator('[data-remind]').count(),2);
    assert.equal(await page.locator('[data-slot]').count(),3);
    assert.equal(await page.locator('#planStart').inputValue(),'2027-01-05T09:30');
    await page.locator('[data-plus="key0"]').click();
    await page.locator('#findAlternative').fill('教师1');
    await page.locator('[data-plus="key1"]').click();
    await page.locator('#oldClass').selectOption('old');
    assert.match(await page.locator('#swapRisk').innerText(),/原课.*两门/);
    await page.locator('[data-slot="2"]').click();
    assert.equal(await page.locator('#oldClass').inputValue(),'');
    assert.equal(await page.locator('#priorities .plan-row').count(),0);
    await page.locator('#periodPreset').selectOption('1');
    assert.equal(await page.locator('#planEnd').inputValue(),'2027-01-21T16:00');
    await page.locator('#periodPreset').selectOption('2');
    assert.equal(await page.locator('#planEnd').inputValue(),'2027-03-10T11:00');
    await page.locator('[data-slot="1"]').click();
    assert.equal(await page.locator('#oldClass').inputValue(),'old');
    assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),true);
    await page.locator('[data-start]').click();
    await page.getByText(/已保存列表 1/).waitFor();
    assert.deepEqual(await page.evaluate(()=>window.autoPlan),{op:'auto',index:0,id:'key0',source:'old',targets:['key0','key1'],confirmed:true,slot:1,start:'2027-01-05T09:30',end:'2027-01-08T16:00'});
    assert.equal(await page.evaluate(()=>window.CampusUI.back()),true);
    assert.match(await page.locator('.batch-times').last().innerText(),/余量未知/);
    const op=name=>page.locator('[data-op="'+name+'"]').first().click();
    await page.locator('#watchList').click();
    await page.locator('[data-remind="key0"]').click();
    await page.locator('.watch-task').waitFor();
    assert.match(await page.locator('.watch-warning').first().innerText(),/通知已关闭/);
    await op('pause');await page.locator('[data-op=resume]').waitFor();
    await op('resume');await page.locator('[data-op=pause]').waitFor();
    await page.locator('#creditLimit').fill('21.5');await op('limit');
    await page.getByText(/学分上限已保存/).waitFor();
    await page.locator('[data-remind="key1"]').click();
    await page.locator('.watch-task[data-id=key1]').waitFor();
    await op('up');
    await page.locator('.watch-task[data-id=key1]:first-of-type').waitFor();
    await op('close');
    await page.evaluate(()=>{window.calls=[];meta.enrollment.openTasks=true;showEnrollment();});
    await page.locator('.watch-task').first().waitFor();
    assert.deepEqual(await page.evaluate(()=>window.calls),['enrollment.watch']);
    assert.equal(await page.locator('#creditLimit').inputValue(),'21.5');
    await op('go');
    await page.locator('.watch-focus').waitFor();
    assert.match(await page.locator('.watch-focus').innerText(),/教师1/);
    await page.locator('#watchList').click();
    await op('remove');
    await page.locator('.watch-task[data-id=key1]').waitFor({state:'detached'});
    assert.equal(await page.locator('.watch-task').count(),1);
    assert.equal(await page.evaluate(()=>window.actions),0);
    assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),true);
    assert.deepEqual(errors,[]);
  }finally{await browser.close();}
});

test('校方选退按钮必须精确匹配教学班，支持选项弹窗、取消和缺失左栏时的退课提示',async()=>{
  const source=await readFile('android/app/src/main/res/raw/enrollment_target.js','utf8');
  const browser=await chromium.launch({headless:true});
  try{
    const page=await browser.newPage({offline:true});
    const run=(drop,activate)=>page.evaluate('('+source+')("class1","COURSE",'+drop+','+activate+')');
    const load=async()=>page.setContent(`<table id="tbKxkc"><tr><td>COURSE</td><td>
      <input type="button" onclick="funXk(this, 'class1', '3')">
      <input type="button" onclick="funXk(this, 'other', '3')"></td></tr></table>
      <table id="tbYxkc"><tr><td>COURSE</td><td><input type="button" onclick="funTx(this, 'class1', '0')"></td></tr></table>
      <dialog><select><option>选修</option><option>必修</option></select><button onclick="this.parentNode.close()">取消</button></dialog>
      <script>window.__classscheActed=false;window.actions=[];function funTx(_,id){actions.push('drop:'+id)}
      function funXk(_,id){actions.push('pick:'+id);document.querySelector('dialog').showModal()}</script>`);
    await load();
    assert.equal(await run(true,false),'ready');
    assert.deepEqual(await page.evaluate(()=>actions),[]);
    await page.locator('#tbKxkc input').first().evaluate(b=>b.disabled=true);
    assert.equal(await run(true,false),'dropOnly');
    assert.match(await run(false,true),/可选列表/);
    await page.locator('#tbKxkc').evaluate(t=>t.remove());
    assert.equal(await run(true,false),'dropOnly');
    assert.deepEqual(await page.evaluate(()=>actions),[]);
    assert.equal(await run(true,true),'opened');
    assert.match(await run(true,true),/已.*发起/);
    assert.deepEqual(await page.evaluate(()=>actions),['drop:class1']);
    await load();
    await page.locator('#tbYxkc').evaluate(t=>t.remove());
    assert.match(await run(true,true),/退选按钮/);
    assert.equal(await run(false,true),'opened');
    await page.locator('dialog select').selectOption('必修');
    await page.getByText('取消').click();
    assert.deepEqual(await page.evaluate(()=>actions),['pick:class1']);
  }finally{await browser.close();}
});

test('校方确认后仅将同域选退课请求升级到 HTTPS，保留参数并等待异步结果',async()=>{
  const script=await readFile('android/app/src/main/res/raw/enrollment_target.js','utf8');
  const browser=await chromium.launch({headless:true});
  try{
    const page=await browser.newPage();
    const url='https://bkjw.njust.edu.cn/njlgdx/xk/getXkInfo?mock';
    await page.route('**/*',r=>r.request().url()===url?r.fulfill({contentType:'text/html',body:
      '<table id="tbKxkc"><tr><td>CODE</td><td><button onclick="funXk(this,\'demo\')">选课</button></td></tr></table>'
    }):r.abort());
    await page.goto(url);
    await page.evaluate(()=>{
      window.calls=[];
      window.$={post(url,data,callback,type){
        calls.push([url,data,type]);window.receive=callback;return {fail(fn){window.reject=fn;}};
      }};
      window.originalConfirm=window.confirm;
      window.funXk=()=>confirm('您是否确定选中该课程！')&&$.post('http://bkjw.njust.edu.cn:80/njlgdx/xk/processXk','test-body',d=>window.notice=d.msgContent,'json');
    });
    const run=()=>page.evaluate('('+script+')("demo","CODE",false,true,"^您是否确定选中该课程！$")');
    assert.equal(await run(),'confirmed');
    assert.equal(await page.evaluate(()=>window.confirm===window.originalConfirm),true);
    assert.equal(await page.evaluate(()=>window.__classscheResult),'pending');
    assert.deepEqual(await page.evaluate(()=>calls),[['https://bkjw.njust.edu.cn/njlgdx/xk/processXk','test-body','json']]);
    assert.notEqual(await run(),'opened');
    await page.evaluate(()=>window.receive({xkFlag:false,msgContent:'时间冲突'}));
    assert.deepEqual(await page.evaluate(()=>[window.__classscheResult,window.notice,calls.length]),['rejected','时间冲突',1]);
    await page.evaluate(()=>window.reject({status:503},'error'));
    assert.equal(await page.evaluate(()=>window.__classscheResult),'http-503');
    await page.evaluate(()=>$.post('https://other.invalid/njlgdx/xk/processXk','other'));
    assert.equal(await page.evaluate(()=>calls[1][0]),'https://other.invalid/njlgdx/xk/processXk');
  }finally{await browser.close();}
});

test('自动换课在点击前复核余量、已选列表和目标按钮，只触发一次',async()=>{
  const target=await readFile('android/app/src/main/res/raw/enrollment_target.js','utf8');
  const auto=await readFile('android/app/src/main/res/raw/enrollment_auto.js','utf8');
  const browser=await chromium.launch({headless:true});
  try{
    const page=await browser.newPage({offline:true});
    await page.setContent('<table id="tbKxkc"><tr><td>NEXT</td><td><button onclick="funXk(this,\'new\')">选课</button></td></tr></table>'+
      '<table id="tbYxkc"><tr><td>OLD</td><td><button onclick="funTx(this,\'old\')">退课</button></td></tr></table>');
    await page.evaluate(()=>{
      window.actions=[];window.funTx=(_,id)=>actions.push('drop:'+id);window.funXk=(_,id)=>actions.push('pick:'+id);
      window.xkkcData=[{11:'new',12:'NEXT',5:0}];window.yxkcData=[{0:'old',22:'OLD'}];
    });
    const args={id:'old',code:'OLD',drop:true,targetId:'new',targetCode:'NEXT',selected:[['old','OLD']]};
    const run=opts=>page.evaluate('('+auto+')(('+target+'),'+JSON.stringify({...args,...opts})+')');
    assert.equal(await run(),'full');
    await page.evaluate(()=>xkkcData[0][5]=1);
    assert.equal(await run({selected:[]}),'changed');
    await page.locator('#tbKxkc button').evaluate(b=>b.disabled=true);
    assert.equal(await run(),'unavailable');
    assert.deepEqual(await page.evaluate(()=>actions),[]);
    await page.locator('#tbKxkc button').evaluate(b=>b.disabled=false);
    assert.equal(await run(),'opened');
    assert.notEqual(await run(),'opened');
    assert.deepEqual(await page.evaluate(()=>actions),['drop:old']);
    const confirmScript=await readFile('android/app/src/main/res/raw/enrollment_confirm.js','utf8');
    const confirmDrop=()=>page.evaluate('('+confirmScript+')("^确定退课吗？$")');
    await page.evaluate(()=>{
      const box=document.createElement('dialog');
      box.innerHTML='<p>确定退课吗？</p><select><option>待选</option></select><button>确定</button><button>取消</button>';
      box.querySelector('button').onclick=()=>actions.push('confirm');
      document.body.append(box);box.showModal();
    });
    assert.equal(await confirmDrop(),'unknown');
    await page.locator('dialog select').evaluate(el=>el.remove());
    assert.equal(await confirmDrop(),'confirmed');
    assert.equal(await confirmDrop(),'unknown');
    assert.deepEqual(await page.evaluate(()=>actions),['drop:old','confirm']);
  }finally{await browser.close();}
});
