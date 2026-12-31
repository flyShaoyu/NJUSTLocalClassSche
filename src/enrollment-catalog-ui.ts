import { ENROLLMENT_WATCH_UI } from "./enrollment-watch-ui.js";
import { GENERAL_EDUCATION_CATALOG } from "./general-education-catalog.js";

/** The catalogue is shared with score statistics; no term offerings or seats are inferred. */
export const ENROLLMENT_CATALOG_LOGIC = String.raw`
function enrollmentText(value){return String(value??'').normalize('NFKC').trim();}
function buildEnrollmentCatalog(catalog,overrides={}){
  if(!catalog||!Array.isArray(catalog.courses)||catalog.courses.length>10000)throw new Error('课程分类目录解析错误：课程列表格式不正确');
  const courses=new Map();
  for(const row of catalog.courses){
    const code=enrollmentText(row?.courseCode).toUpperCase(),name=String(row?.courseName??'').trim(),category=String(row?.category??'').trim();
    if(!/^[A-Z0-9]{8}$/.test(code)||!name||!category)throw new Error('课程分类目录解析错误：课程号、名称或分类缺失');
    if(!courses.has(code))courses.set(code,{courseCode:code,courseName:name,names:[],categories:[]});
    const item=courses.get(code);
    if(!item.names.includes(name))item.names.push(name);
    if(!item.categories.includes(category))item.categories.push(category);
  }
  return [...courses.values()].map(item=>{
    const raw=overrides?.['code:'+item.courseCode],corrected=typeof raw==='string'?raw.trim().slice(0,50):'';
    return {...item,officialCategories:[...item.categories],categories:corrected?[corrected]:item.categories,corrected:!!corrected,conflict:!corrected&&item.categories.length>1};
  });
}
function filterEnrollmentCatalog(items,keyword='',category=''){
  const tokens=enrollmentText(keyword).toLocaleLowerCase().split(/[\s,，;；]+/).filter(Boolean);
  return items.filter(item=>{
    if(category==='__conflict__'&&!item.conflict)return false;
    if(category&&category!=='__conflict__'&&!item.categories.includes(category))return false;
    const haystack=enrollmentText(item.courseCode+' '+item.names.join(' ')+' '+(item.teacher||'')+' '+(item.group||'')).toLocaleLowerCase();
    return tokens.every(token=>haystack.includes(token));
  });
}

function enrollmentSlots(item){
  return (item.meetings||[]).map(m=>{
    const weeks=new Set();
    for(const token of String(m.weeks).match(/\d+(?:-\d+)?/g)||[]){
      const [first,last=first]=token.split('-').map(Number);
      for(let w=first;w<=last&&w<=30;w++)weeks.add(String(w));
    }
    const [first,last=first]=(String(m.periods).match(/\d+/g)||[]).map(Number);
    const period=first>0&&last>=first?(first===last?String(first):first+'-'+last):'';
    return {day:m.weekday,weeks,period};
  });
}
// At least one match per field. A meeting must satisfy all active time fields together.
function enrollmentRank(item,{category,credits,day,period,week}){
  const categories=category.filter(c=>item.categories.includes(c)).length;
  if((category.length&&!categories)||(credits.length&&!credits.includes(item.credits)))return -1;
  if(!day.length&&!period.length&&!week.length)return categories;
  const slots=item.slots.filter(slot=>
    (!day.length||day.includes(slot.day))&&(!period.length||period.includes(slot.period))&&
    (!week.length||week.some(w=>slot.weeks.has(w))));
  if(!slots.length)return -1;
  return categories+day.filter(d=>slots.some(s=>s.day===d)).length+
    period.filter(p=>slots.some(s=>s.period===p)).length+week.filter(w=>slots.some(s=>s.weeks.has(w))).length;
}
`;

export const buildEnrollmentCatalogScript = (): string => String.raw`
__CATALOG_LOGIC__
__WATCH_UI__
let generalCatalog = __PUBLIC_CATALOG__;
// enrollment-catalog-v8: standalone plans require native time-window and slot validation.
let enrollmentItems=[],enrollmentMatches=[],enrollmentPage=1;
const enrollmentPageSize=30;
function showEnrollment(){
  page='enrollment';clearError();root.className='page enrollment-page';
  let overrides={},storageWarning='';
  try{const raw=localStorage.getItem('classsche.general-education.categories.v1');if(raw){const value=JSON.parse(raw);if(!value||typeof value!=='object'||Array.isArray(value))throw new Error('格式错误');overrides=value;}}
  catch(_){storageWarning='本机分类更正读取失败，暂用校方原始分类，原数据未覆盖。';}
  try{enrollmentItems=buildEnrollmentCatalog(generalCatalog,overrides);}catch(err){error(err);root.innerHTML=empty('search','课程分类目录无法读取','请返回后重试，或在成绩页更新分类表');return;}
  const labels=[...new Set([...(generalCatalog.categories||[]),...enrollmentItems.flatMap(item=>item.categories)])].filter(category=>enrollmentItems.some(item=>item.categories.includes(category)));
  const key='classsche.enrollment.stars.v1';
  let stars=new Set(),readable=true;
  try{
    const saved=JSON.parse(localStorage.getItem(key)||'[]');
    if(!Array.isArray(saved)||!saved.every(code=>typeof code==='string'))throw new Error();
    stars=new Set(saved);
  }catch(_){readable=false;storageWarning+='星标读取失败，原记录已保留。';}
  root.innerHTML='<form class="searchbar" id="enrollmentSearch"><input id="enrollmentKeyword" maxlength="120" placeholder="搜索课程名称或课程号" aria-label="课程名称或课程号"><button class="primary">搜索</button></form><div class="toolbar-note" id="batchRow" hidden><label for="batch">选课类别</label><select id="batch"><option value="">本地通识目录</option></select><button type="button" class="link" id="readEntry">读取教务</button><button type="button" class="link" id="watchList" hidden>抢课任务</button></div><div id="batchDetail" hidden></div><div id="catalog"><div class="toolbar-note" id="catalogFilters"><label for="enrollmentCategory" class="cn">分类</label><select id="enrollmentCategory"></select><button type="button" class="link" id="clearEnrollment">重置</button></div></div><p class="summary" id="enrollmentSummary" aria-live="polite"></p><div id="enrollmentResults"></div><nav class="pagination" aria-label="课程目录翻页"><button class="secondary" id="enrollmentPrevious">上一页</button><span id="enrollmentPageLabel"></span><button class="secondary" id="enrollmentNext">下一页</button></nav>';
  const warnings=[generalCatalog.cacheWarning,storageWarning].filter(Boolean);if(warnings.length)error(new Error(warnings.join(' ')));
  const byCode=new Map(enrollmentItems.map(item=>[item.courseCode,item]));
  const nameKey=name=>enrollmentText(name).replace(/\s+/g,'').toLowerCase();
  const directoryNames=new Set();
  function indexStars(){
    directoryNames.clear();
    for(const item of enrollmentItems)if(stars.has(item.courseCode)){
      for(const name of item.names)directoryNames.add(nameKey(name));
    }
  }
  indexStars();
  const el=id=>document.getElementById(id);
  const keyword=el('enrollmentKeyword'),category=el('enrollmentCategory'),batch=el('batch'),detail=el('batchDetail'),load=el('readEntry');
  let watch=null;
  const preference='classsche.enrollment.lastBatch.v1';
  let activeList=enrollmentItems,activeGroup='',groups=null,batches=[],current=null,split=false;
  let filters={category:[],credits:[],day:[],period:[],week:[]};
  const withCatalog=(item,row)=>{
    const info=byCode.get(enrollmentText(item.courseCode).toUpperCase());
    const categories=info?.categories||(current.label.includes('通识')?['未分类']:[]);
    const starKey='section:'+(item.sectionKey||JSON.stringify([current.term,item.courseCode,item.teacher,item.sequence,item.times,item.rooms,row]));
    const inherited=current.label.includes('通识')&&directoryNames.has(nameKey(item.courseName));
    const exception='omit:'+encodeURIComponent(nameKey(item.courseName))+':'+starKey;
    return {...item,live:true,row,starKey,inherited,exception,slots:enrollmentSlots(item),names:[item.courseName],categories,credits:enrollmentText(item.credits).replace(/\.0+$/,''),conflict:info?.conflict||false};
  };
  category.add(new Option('全部分类',''));
  for(const label of labels)category.add(new Option(label+'（'+enrollmentItems.filter(item=>item.categories.includes(label)).length+'）',label));
  category.add(new Option('分类待核对','__conflict__'));
  function apply(){
    enrollmentPage=1;
    enrollmentMatches=filterEnrollmentCatalog(activeList,keyword.value,current?'':category.value)
      .map(item=>({...item,rank:item.live?enrollmentRank(item,filters):0})).filter(item=>item.rank>=0)
      .map(item=>({...item,drop:activeGroup==='selected',split,starred:stars.has(item.starKey||item.courseCode)||!!(item.inherited&&!stars.has(item.exception)),readable}))
      .sort((a,b)=>(split?Number(!!a.repeated)-Number(!!b.repeated):0)||b.rank-a.rank||Number(b.starred)-Number(a.starred));
    renderEnrollmentResults();
  }
  el('enrollmentResults').onclick=event=>{
    const operation=event.target.closest('[data-operation]');
    if(operation&&current){
      const item=activeList[Number(operation.dataset.operation)];
      if(item?.canAct&&window.CampusBridge?.reviewSection){
        window.CampusBridge.reviewSection(Number(batch.value),activeGroup==='selected',item.row,item.sectionKey);
      }else error(new Error('请使用支持选退课的完整安装包'));
      return;
    }
    const button=event.target.closest('[data-star-course]');
    if(!button||!readable)return;
    const code=button.dataset.starCourse,next=new Set(stars);
    if(current){
      const item=activeList[Number(button.dataset.row)];
      if(!item||item.starKey!==code)return;
      if(button.getAttribute('aria-pressed')==='true'){
        next.delete(code);
        if(item.inherited)next.add(item.exception);
      }else{
        next.delete(item.exception);
        if(!item.inherited)next.add(code);
      }
    }else{
      if(next.has(code))next.delete(code);else next.add(code);
      // Re-adding a directory star includes all its sections again.
      for(const name of byCode.get(code).names){
        const prefix='omit:'+encodeURIComponent(nameKey(name))+':';
        for(const entry of next)if(entry.startsWith(prefix))next.delete(entry);
      }
    }
    try{localStorage.setItem(key,JSON.stringify([...next]));}
    catch(_){error(new Error('星标保存失败，请检查本机存储空间'));return;}
    stars=next;indexStars();apply();
  };
  function filtersPanel(){
    const panel=el('batchFilters');
    panel.innerHTML='';
    const distinct=values=>[...new Set(values.filter(Boolean))];
    const group=(key,title,options)=>{
      if(!options.length)return;
      const line=document.createElement('div');
      line.className='filter-line';
      line.innerHTML='<strong>'+title+'</strong><div>'+options.map(([id,text])=>'<button type="button" data-field="'+key+'" data-choice="'+e(id)+'" aria-pressed="'+filters[key].includes(id)+'">'+e(text)+'</button>').join('')+'</div>';
      panel.appendChild(line);
    };
    if(current.label.includes('通识')){
      group('category','类别',distinct(activeList.flatMap(i=>i.categories)).map(c=>[c,c]));
    }
    group('credits','学分',distinct(activeList.map(i=>i.credits)).sort((a,b)=>a-b).map(c=>[c,c+' 分']));
    group('day','星期',Array.from('一二三四五六日',n=>['星期'+n,'周'+n]));
    const periods=distinct(activeList.flatMap(i=>i.slots.map(s=>s.period))).sort((a,b)=>a.localeCompare(b,'zh-CN',{numeric:true}));
    group('period','节次',periods.map(p=>[p,p+'节']));
    const weeks=distinct(activeList.flatMap(i=>i.slots.flatMap(s=>[...s.weeks]))).sort((a,b)=>a-b);
    group('week','周次',weeks.map(w=>[w,w]));
    const count=Object.values(filters).flat().length;
    el('filterTitle').textContent=count?'筛选 · 已选 '+count+' 项':(current.label.includes('通识')?'类别 · ':'')+'学分 · 星期 · 节次 · 周次';
    el('filterReset').disabled=!count;
  }
  function clearFilters(){for(const key of Object.keys(filters))filters[key]=[];}
  function changeGroup(key,keep=false){
    activeGroup=key;
    split=key==='available'&&current.label.includes('必修');
    activeList=groups[key];
    if(!keep)clearFilters();
    for(const button of detail.querySelectorAll('[data-group]'))button.setAttribute('aria-pressed',String(button.dataset.group===key));
    filtersPanel();apply();
  }
  const showList=visible=>{
    for(const node of [el('enrollmentResults'),el('enrollmentSummary'),el('enrollmentPageLabel').parentElement])node.hidden=!visible;
  };
  function remember(){
    try{localStorage.setItem(preference,current?JSON.stringify([current.label,current.phase]):'');}catch(_){}
  }
  async function readBatch(refresh=false,check=null){
    const index=Number(batch.value);
    if(batch.disabled)return;
    current=batch.value===''?null:batches[index];
    const previous=activeGroup;
    groups=null;activeGroup='';split=false;
    clearError();category.value='';
    if(!refresh){keyword.value='';clearFilters();}
    el('catalog').hidden=!!current;
    detail.hidden=!current;detail.replaceChildren();showList(!current);
    keyword.placeholder=current?'搜索课程、课程号或教师':'搜索课程名称或课程号';
    if(!current){activeList=enrollmentItems;apply();return;}
    activeList=[];apply();
    if(!current.canRead){detail.innerHTML='<p class="summary">校方未提供可读取的课程详情</p>';return;}
    detail.innerHTML='<p class="summary">正在读取课程…</p>';
    batch.disabled=load.disabled=true;
    try{
      const data=await request('enrollment.courses',{index,refresh});
      if(data.watch&&watch)watch.sync(data.watch);
      groups={available:data.available.map(withCatalog),selected:data.selected.map(withCatalog)};
      const selected=groups.selected;
      const partial=selected.some(item=>!item.meetings.length||item.meetings.length<item.times.split('\n').length);
      detail.innerHTML='<div class="batch-tabs"><button data-group="available">可选 '+groups.available.length+'</button><button data-group="selected">已选 '+selected.length+'</button></div>'+
        '<div class="filter-box"><div class="filter-head"><button id="filterToggle" aria-expanded="false"><b>筛选</b><span id="filterTitle"></span></button><button id="filterReset">重置</button></div><div id="batchFilters" hidden></div></div>'+
        (partial?'<p class="summary">部分课程时间不完整，预览只显示已确认时段。</p>':'');
      for(const button of detail.querySelectorAll('[data-group]')){
        button.dataset.empty=String(!groups[button.dataset.group].length);
        button.onclick=()=>changeGroup(button.dataset.group);
      }
      el('filterToggle').onclick=()=>{
        const panel=el('batchFilters');panel.hidden=!panel.hidden;
        el('filterToggle').setAttribute('aria-expanded',String(!panel.hidden));
      };
      el('filterReset').onclick=()=>{clearFilters();filtersPanel();apply();};
      el('batchFilters').onclick=event=>{
        const btn=event.target.closest('[data-field]');if(!btn)return;
        const {field,choice}=btn.dataset,values=filters[field];
        if(values.includes(choice))values.splice(values.indexOf(choice),1);else values.push(choice);
        filtersPanel();apply();
      };
      changeGroup(refresh&&previous?previous:groups.available.length?'available':'selected',refresh);
      showList(true);
      if(check){
        const exists=selected.some(item=>item.sectionKey===check.key);
        const sameCourse=selected.some(item=>item.courseCode===check.code);
        const confirmed=check.drop?!exists&&!sameCourse:exists;
        if(confirmed&&check.drop)return;
        const text=confirmed?'已选列表中已有该教学班':'已选列表未确认变更，请先核对，避免重复操作';
        detail.insertAdjacentHTML('beforeend','<p class="summary" role="status">'+text+'</p>');
      }
    }catch(err){detail.replaceChildren();error(err);}
    finally{batch.disabled=load.disabled=false;watch?.update();}
  }
  window.previewEnrollment=async()=>{
    try{await request('enrollment.preview',{index:current?Number(batch.value):-1,term:current?.term||''});}catch(err){error(err);}
  };
  window.refreshEnrollment=(index,drop,key)=>{
    const code=groups?.selected.find(item=>item.sectionKey===key)?.courseCode;
    if(current&&Number(batch.value)===index)void readBatch(true,{drop,key,code});
  };
  if(meta.enrollment?.readOnlyEntry){
    el('batchRow').hidden=false;
    batch.onchange=()=>{void readBatch();remember();last=current?[current.label,current.phase]:[];load.textContent=current?'刷新':'读取教务';};
    let last=[];
    try{const saved=JSON.parse(localStorage.getItem(preference)||'[]');if(Array.isArray(saved))last=saved;}catch(_){}
    async function loadBatches(target=null){
      if(load.disabled){error(new Error('正在读取课程，请稍后再查看任务'));return;}
      if(current&&!target){await readBatch(true);return;}
      clearError();batch.disabled=load.disabled=true;load.textContent='读取中…';
      try{
        batches=(await request('enrollment.batches')).batches;
        batch.options.length=1;
        for(const [index,item] of batches.entries()){
          const same=batches.filter(b=>b.label===item.label).length>1;
          batch.add(new Option(item.label+(same?' · '+item.phase:''),String(index)));
        }
        if(!batches.length||target&&!batches.some(b=>b.watchKey===target.batch)){
          load.textContent=batches.length?'读取教务':'暂无批次';
          batch.disabled=false;batch.value='';await readBatch();
          if(target)error(new Error('原选课批次暂时不可用'));
          return;
        }
        const exact=target?batches.findIndex(b=>b.watchKey===target.batch):batches.findIndex(b=>b.label===last[0]&&b.phase===last[1]);
        const fallback=batches.findIndex(b=>b.label===last[0]);
        batch.value=String(exact>=0?exact:Math.max(0,fallback));
        load.textContent='刷新';
      }catch(err){load.textContent='读取教务';error(err);return;}
      finally{load.disabled=batch.disabled=false;}
      await readBatch();
      remember();
      if(target&&groups){
        const group=groups.selected.some(item=>item.sectionKey===target.id)?'selected':'available';
        keyword.value=target.code;changeGroup(group);
        const pos=enrollmentMatches.findIndex(item=>item.sectionKey===target.id);
        if(pos<0){error(new Error('原教学班已不在列表中，请核对同课程号的其他班次'));return;}
        enrollmentPage=Math.floor(pos/enrollmentPageSize)+1;renderEnrollmentResults();
        const row=enrollmentMatches[pos].row;
        const card=root.querySelector('[data-star-course][data-row="'+row+'"]')?.closest('article');
        card?.classList.add('watch-focus');card?.scrollIntoView({block:'center'});
      }
    }
    load.onclick=()=>loadBatches();
    if(meta.enrollment.watch)watch=installEnrollmentWatch({button:el('watchList'),locate:loadBatches,
      snapshot:()=>({groups,batches,index:batch.value,current,loading:load.disabled}),
      async select(value){
        if(load.disabled)throw new Error('正在读取，请稍后再试');
        if(value==='reload')await loadBatches();
        else{batch.value=value;await readBatch();remember();load.textContent='刷新';}
      }});
    if(watch&&meta.enrollment.openTasks)el('watchList').click();
    else if(last.length)void load.onclick();
  }
  document.getElementById('enrollmentSearch').onsubmit=event=>{event.preventDefault();apply();};
  document.getElementById('enrollmentKeyword').oninput=apply;
  document.getElementById('enrollmentCategory').onchange=apply;
  document.getElementById('clearEnrollment').onclick=()=>{document.getElementById('enrollmentKeyword').value='';document.getElementById('enrollmentCategory').value='';apply();};
  document.getElementById('enrollmentPrevious').onclick=()=>{enrollmentPage--;renderEnrollmentResults();};
  document.getElementById('enrollmentNext').onclick=()=>{enrollmentPage++;renderEnrollmentResults();};
  apply();
}
function metaEnrollmentButton(item){
  if(!meta.enrollment?.manualActions)return '';
  if(item.drop&&!item.canAct)return '<span class="drop-blocked">缺少教学班标识</span>';
  return '<div class="section-buttons">'+'<button class="section-action'+(item.drop?' drop':'')+'" data-operation="'+item.row+'"'+(item.canAct?'':' disabled')+'>'+(item.drop?'退课':'选课')+'</button></div>';
}
function enrollmentCard(item){
  const star='<button type="button" class="star'+(item.starred?' on':'')+'" data-row="'+(item.row??'')+'" data-star-course="'+e(item.starKey||item.courseCode)+'" aria-pressed="'+item.starred+'" aria-label="'+e((item.starred?'取消星标：':'加星：')+item.courseName)+'"'+(item.readable?'':' disabled')+'>'+'<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 2.7 15 9l6.9 1-5 4.9 1.2 6.8L12 18.4l-6.1 3.3 1.2-6.8-5-4.9L9 9Z"/></svg></button>';
  const title='<div class="enrollment-heading"><h3>'+e(item.courseName)+'</h3></div>'+star;
  const badges=item.categories.map(category=>'<span class="badge">'+e(category)+'</span>').join('');
  const meta='<div class="enrollment-meta"><span>'+e(item.courseCode)+'</span><div class="enrollment-labels">'+badges+'</div></div>';
  if(item.live){
    const info=[item.teacher,item.group,item.kind,item.credits&&item.credits+' 学分'].filter(Boolean);
    if(!item.drop&&'seats' in item)info.push(Number.isInteger(item.seats)?'余量 '+item.seats:'余量未知');
    const slots=item.meetings.map(m=>[m.weeks,m.weekday,m.periods,m.classroom].filter(Boolean).join(' '));
    const incomplete=!slots.length||slots.length<item.times.split('\n').length;
    const raw=[item.weeks,item.times,item.rooms].filter(Boolean).map(value=>value.replace(/\n/g,' / ')).join(' · ');
    const button=metaEnrollmentButton(item);
    return '<article class="card enrollment-course'+(item.split&&item.repeated?' repeated':'')+'">'+title+meta+button+
      '<div class="batch-times">'+e(info.join(' · '))+slots.map(slot=>'<p>'+e(slot)+'</p>').join('')+
      (incomplete?'<p>校方原文 · '+e(raw||'暂无上课时间')+'</p>':'')+'</div></article>';
  }
  return '<article class="card enrollment-course">'+title+meta+
    (item.corrected?'<p class="hint enrollment-extra">本机分类更正 · 校方原表：'+e(item.officialCategories.join(' / '))+'</p>':'')+
    (item.names.length>1?'<p class="hint enrollment-extra">原表名称：'+e(item.names.join(' / '))+'</p>':'')+
    (item.conflict?'<p class="hint enrollment-extra">分类待核对：校方原表包含多个分类，已保留全部标注。</p>':'')+'</article>';
}
function renderEnrollmentResults(){
  const total=enrollmentMatches.length,pages=Math.max(1,Math.ceil(total/enrollmentPageSize));
  enrollmentPage=Math.min(pages,Math.max(1,enrollmentPage));
  document.getElementById('enrollmentSummary').textContent= '找到 '+total+(document.getElementById('batch').value!==''?' 条课程记录':' 门课程')+(document.getElementById('enrollmentCategory').value==='__conflict__'?' · 原表同课程号存在多个分类，需核对':'');
  const group=document.querySelector('.batch-tabs [aria-pressed="true"]');
  const noRecords=group&&group.dataset.empty==='true';
  document.getElementById('enrollmentResults').innerHTML=total?enrollmentMatches.slice((enrollmentPage-1)*enrollmentPageSize,enrollmentPage*enrollmentPageSize).map((item,i,list)=>{
    const divider=item.split&&item.repeated&&(!i||!list[i-1].repeated);
    return (divider?'<div class="repeat-divider">以下课程已有同课程号的已选记录</div>':'')+enrollmentCard(item);
  }).join(''):noRecords?empty('search',group.dataset.group==='available'?'该批次未返回可选记录':'该批次未返回已选记录','可以切换批次查看其他课程'):empty('search','没有匹配的课程','调整课程关键词或分类后再试试');
  document.getElementById('enrollmentPrevious').disabled=enrollmentPage===1;
  document.getElementById('enrollmentNext').disabled=enrollmentPage===pages;
  document.getElementById('enrollmentPageLabel').textContent=enrollmentPage+' / '+pages;
}
`.replace("__CATALOG_LOGIC__", ENROLLMENT_CATALOG_LOGIC)
  .replace("__WATCH_UI__", ENROLLMENT_WATCH_UI)
  .replace("__PUBLIC_CATALOG__", JSON.stringify(GENERAL_EDUCATION_CATALOG).replace(/</g, "\\u003c").replace(/\u2028/g, "\\u2028").replace(/\u2029/g, "\\u2029"));
