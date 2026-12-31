import test from 'node:test';
import assert from 'node:assert/strict';
import vm from 'node:vm';
import {readFile} from 'node:fs/promises';
import {chromium} from 'playwright';
import {GENERAL_EDUCATION_CATALOG} from '../dist/general-education-catalog.js';
import {ENROLLMENT_CATALOG_LOGIC} from '../dist/enrollment-catalog-ui.js';
import {renderCampusToolsPage} from '../dist/campus-tools-ui.js';

const logic=vm.runInNewContext(ENROLLMENT_CATALOG_LOGIC+';({buildEnrollmentCatalog,filterEnrollmentCatalog})');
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
    await chip('period',0).click();
    assert.equal(await page.locator('.enrollment-course').count(),3);
    await chip('period',1).click();
    assert.equal(await page.locator('.enrollment-course').count(),1);
    await chip('week',1).click();
    assert.equal(await page.locator('.enrollment-course').count(),0);
    await chip('week',6).click();
    assert.equal(await page.locator('.enrollment-course').count(),1);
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
