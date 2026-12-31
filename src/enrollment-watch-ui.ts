/** Task management is separate from the native confirmation for school operations. */
export const ENROLLMENT_WATCH_UI = String.raw`
function installEnrollmentWatch({button,locate,snapshot,select}){
  const presets=[
    ['二选','2027-01-05T09:30','2027-01-08T16:00'],
    ['补退选（一）','2027-01-14T09:30','2027-01-21T16:00'],
    ['补退选（二）','2027-02-16T09:30','2027-03-10T11:00']
  ];
  const stamp=ms=>new Date(ms+8*3600000).toISOString().slice(0,16).replace('T',' ');
  const defaultPeriod=Math.max(0,presets.findIndex(p=>Date.parse(p[2]+':00+08:00')>Date.now()));
  const drafts=presets.map(()=>({start:presets[defaultPeriod][1],end:presets[defaultPeriod][2],targets:[],source:'',key:'',search:''}));
  let busy=false,slot=1,pageView=null,offset=0;
  const draft=()=>drafts[slot-1];
  const field=id=>pageView.querySelector('#'+id);
  const sync=state=>{
    meta.enrollment.watch=state;
    button.textContent='抢课'+(state.items.length?' '+state.items.length:'');
    button.classList.toggle('has-seats',state.items.some(x=>x.state==='ready'));
  };
  const label=x=>[x.courseName||x.name,x.courseCode||x.code,x.teacher,x.weeks,x.times,x.rooms].filter(Boolean).join(' · ').replace(/\n/g,' / ');
  const close=()=>{
    if(!pageView)return false;
    pageView.remove();pageView=null;root.hidden=false;campusSection('list');window.scrollTo(0,offset);return true;
  };
  window.closeEnrollmentWatch=close;
  function open(){
    if(pageView||busy)return;
    offset=window.scrollY;root.hidden=true;campusSection('watch');
    pageView=document.createElement('main');
    pageView.className='page watch-sheet';root.after(pageView);window.scrollTo(0,0);
    pageView.onclick=handle;
    draw();
    void change({op:'list'});
  }
  function renderOptions(){
    const {groups,current}=snapshot(),d=draft();
    const matching=!d.key||d.key===current?.watchKey;
    const sources=(groups?.selected||[]).filter(x=>x.canAct);
    const selected=new Set(groups?.selected.map(x=>x.sectionKey));
    const options=(groups?.available||[]).filter(x=>x.canAct&&Number.isInteger(x.seats)&&!selected.has(x.sectionKey));
    const key=d.search.trim().toLowerCase();
    const results=options.filter(x=>label(x).toLowerCase().includes(key));
    const occupied=meta.enrollment.watch.items.some(t=>t.slot===slot);
    const list=field('alternatives');
    list.innerHTML=results.slice(0,60).map(x=>{
      const tracked=meta.enrollment.watch.items.some(t=>t.id===x.sectionKey);
      const added=d.targets.some(t=>t.sectionKey===x.sectionKey);
      return '<div class="plan-row"><span>'+e(label(x))+' · 余量 '+x.seats+'</span>'+
        (!occupied&&matching&&!added?'<button data-plus="'+e(x.sectionKey)+'">＋ 加入</button>':'')+
        (!tracked&&!x.repeated?'<button data-remind="'+e(x.sectionKey)+'">加提醒</button>':'')+'</div>';
    }).join('')+(results.length>60?'<p>显示前 60 个教学班，可搜索缩小范围。</p>':'');
    if(!results.length)list.textContent=groups?'没有匹配的可用教学班':'请先读取教务并选择类别';
    field('priorities').innerHTML=d.targets.map((x,i)=>'<div class="plan-row"><span>'+(i+1)+'. '+e(label(x))+'</span>'+
      (i?'<button data-raise="'+i+'">上移</button>':'')+'<button data-minus="'+i+'">移除</button></div>').join('');
    const old=field('oldClass');
    old.options.length=1;
    if(matching)for(const x of sources)old.add(new Option(label(x),x.sectionKey));
    if(d.source&&!sources.some(x=>x.sectionKey===d.source)&&matching)old.add(new Option('原课已变化，请重新选择',d.source));
    old.value=d.source;
    const source=sources.find(x=>x.sectionKey===d.source);
    old.disabled=occupied||!matching;
    field('swapRisk').textContent=!matching?'本列表属于其他选课类别，请切回原类别或移除备选。':source?
      '将先退「'+label(source)+'」。退课后名额会释放，若新课被抢走或网络中断，可能两门都没选上。':'';
    const start=field('startPlan');
    start.disabled=occupied||!matching||!d.targets.length||!!d.source&&!source||!groups;
    start.textContent=occupied?'该列表已保存，移除任务后可重设':d.source?'开启自动换课':'开启自动选课';
  }
  function draw(){
    if(!pageView)return;
    const state=meta.enrollment.watch,d=draft(),{batches,index,loading}=snapshot();
    pageView.innerHTML='<nav class="tabs">'+drafts.map((_,i)=>'<button class="tab '+(slot===i+1?'active':'')+'" data-slot="'+(i+1)+'">列表 '+(i+1)+(state.items.some(t=>t.slot===i+1)?' · 已存':'')+'</button>').join('')+'</nav>'+
      '<section class="card auto-plan">'+
      '<div class="row between"><h3>抢课时段 · 北京时间</h3><button class="link" data-op="close">返回选课</button></div>'+
      '<select id="periodPreset" aria-label="抢课时段">'+presets.map(([name,a,b],i)=>'<option value="'+i+'">'+name+'　'+a.slice(5).replace('T',' ')+' 至 '+b.slice(5).replace('T',' ')+'</option>').join('')+'<option value="">自定义</option></select>'+
      '<label class="watch-time">开始<input type="datetime-local" id="planStart" required value="'+d.start+'"></label>'+
      '<label class="watch-time">结束<input type="datetime-local" id="planEnd" required value="'+d.end+'"></label>'+
      '<p class="muted">约每 12～18 分钟检查一次，系统省电时可能推迟。时段内只在校方开放时执行。</p>'+
      (state.notify?'':'<p class="watch-warning">系统通知已关闭，请在手机设置中允许本应用发送通知。</p>')+
      '</section><section class="card auto-plan"><h3>选择教学班</h3>'+
      '<div class="row"><select class="grow" id="watchBatch" aria-label="选课类别"><option value="" disabled>选择类别</option></select>'+
      '<button class="link" data-op="read">'+(loading?'读取中…':index?'刷新':'读取教务')+'</button></div>'+
      '<input type="search" id="findAlternative" placeholder="搜索课程名、课程号或教师" aria-label="搜索教学班">'+
      '<div id="alternatives"></div><p class="muted">加提醒只通知余量变化。加入列表后，按优先级自动选入其中一门。</p>'+
      '<div id="priorities"></div><label for="oldClass">有名额后先退哪门课？</label>'+
      '<select id="oldClass"><option value="">不退课，直接选入</option></select>'+
      '<p class="watch-warning" id="swapRisk"></p><button class="primary" data-start id="startPlan">开启自动选课</button></section>'+
      '<section class="card"><h3>已保存的任务</h3><div class="watch-limit"><label for="creditLimit">学分上限</label><input type="number" inputmode="decimal" min="0" max="999" step="0.1" id="creditLimit" placeholder="不限" value="'+e(state.limit||'')+'"><button data-op="limit">保存</button></div>'+
      '<p id="watchMessage" role="status"></p>'+(state.items.map(taskHtml).join('')||'<div class="watch-empty">暂无任务</div>')+'</section>';
    const picker=field('watchBatch');
    batches.forEach((b,i)=>picker.add(new Option(b.label+' · '+b.phase,String(i))));
    picker.value=index;picker.disabled=loading;
    picker.onchange=()=>read(picker.value);
    const preset=field('periodPreset');
    const currentPreset=()=>{const i=presets.findIndex(p=>d.start===p[1]&&d.end===p[2]);preset.value=i<0?'':String(i);};
    currentPreset();
    preset.onchange=()=>{
      if(!preset.value){field('planStart').focus();return;}
      const [,a,b]=presets[Number(preset.value)];
      field('planStart').value=d.start=a;field('planEnd').value=d.end=b;
    };
    field('planStart').oninput=event=>{d.start=event.target.value;currentPreset();};
    field('planEnd').oninput=event=>{d.end=event.target.value;currentPreset();};
    field('findAlternative').value=d.search;
    field('findAlternative').oninput=event=>{d.search=event.target.value;renderOptions();};
    field('oldClass').onchange=event=>{d.source=event.target.value;d.key=d.targets.length||d.source?snapshot().current.watchKey:'';renderOptions();};
    renderOptions();
  }
  const taskHtml=(task,i)=>{
    const paused=task.state==='paused',done=task.state==='done';
    const checked=task.checked?new Date(task.checked).toLocaleString('zh-CN',{month:'numeric',day:'numeric',hour:'2-digit',minute:'2-digit'}):'';
    const subtitle=[task.term,task.label,task.code,task.teacher].filter(Boolean).join(' · ');
    const control=(op,text)=>'<button data-op="'+op+'">'+text+'</button>';
    return '<article class="watch-task" data-id="'+e(task.id)+'"><h3>'+(task.slot?'列表 '+task.slot+' · ':(i+1)+'. ')+e(task.name)+'</h3>'+
       (task.start?'<p>'+stamp(task.start)+' 至 '+stamp(task.end)+' · 北京时间</p>':'')+
       (task.targets?'<p>'+ (task.source?'自动换课 · 先退「'+e(label(task.source))+'」':'自动选课 · 不退课')+'</p><p>'+task.targets.map((t,n)=>(n+1)+'. '+e(label(t))).join('<br>')+'</p>':
      '<p>'+e(subtitle)+'</p><p>'+e([task.times,task.rooms].filter(Boolean).join(' · '))+'</p>')+
      '<div class="watch-status '+e(task.state)+'"><b>'+e(({running:'执行中',paused:'已暂停',waiting:task.start>Date.now()?'未开始':'监测中',ready:'有余量',done:'已完成'})[task.state])+'</b>'+
      '<span>'+e(task.reason)+'</span></div><div class="watch-controls">'+
      (checked?'<small>'+e(checked)+'</small>':'')+control('go','查看')+(i&&!done?control('up','上移'):'')+
      (done?'':control(paused?'resume':'pause',paused?'恢复':'暂停'))+control('remove','移除')+'</div></article>';
  };
  function message(text){
    if(!pageView)return;
    const node=field('watchMessage');
    node.textContent=text;node.scrollIntoView({block:'center'});
  }
  async function read(index){
    if(busy||snapshot().loading)return;
    busy=true;
    try{await select(index);}catch(err){message(err.message);}
    finally{busy=false;draw();if(status.textContent)window.scrollTo(0,0);}
  }
  async function change(data){
    if(busy)return;
    busy=true;
    try{
      sync(await request('enrollment.watch',data));
      if(data.op==='auto')Object.assign(drafts[data.slot-1],{targets:[],source:'',search:'',key:''});
      draw();
      if(data.op==='limit')message('学分上限已保存，下次检查时生效。');
      if(data.op==='auto'||data.op==='add')message(data.op==='auto'?'已保存列表 '+data.slot:'已添加提醒');
    }catch(err){message(err.message);}
    finally{busy=false;}
  }
  async function handle(event){
    const btn=event.target.closest('button');if(!btn)return;
    const {op,plus,minus,raise,remind}=btn.dataset;
    if(op==='close'){close();return;}
    if(busy)return;
    if(btn.dataset.slot){slot=Number(btn.dataset.slot);draw();return;}
    if(op==='read'){await read('reload');return;}
    if(op){
      const id=btn.closest('[data-id]')?.dataset.id;
      const task=meta.enrollment.watch.items.find(t=>t.id===id);
      if(op==='go'){close();await locate(task);return;}
      if(op==='limit'){
        const input=field('creditLimit');
        if(input.reportValidity())await change({op,limit:Number(input.value)});
        return;
      }
      if(op==='remove'&&!confirm('移除此任务？不会退选课程。'))return;
      if(op==='resume'&&task?.targets&&!confirm('请先核对已选列表，确认恢复自动提交？'))return;
      await change({op,id});return;
    }
    const d=draft(),{groups,index,current,loading}=snapshot();
    if(minus!==undefined||raise!==undefined){
      if(minus!==undefined)d.targets.splice(Number(minus),1);
      else d.targets.splice(Number(raise)-1,0,d.targets.splice(Number(raise),1)[0]);
      if(!d.targets.length)d.key=d.source='';
      renderOptions();return;
    }
    if(!groups||loading)return;
    const item=groups.available.find(x=>x.sectionKey===(plus||remind));
    if(plus&&item){
      d.key=current.watchKey;d.targets.push(item);renderOptions();return;
    }
    if(!remind&&!btn.hasAttribute('data-start'))return;
    if(!field('planStart').reportValidity()||!field('planEnd').reportValidity())return;
    if(d.end<=d.start||Date.parse(d.end+':00+08:00')<=Date.now()){message('结束时间须晚于开始时间和当前时间');return;}
    const times={start:d.start,end:d.end,index:Number(index)};
    const range=d.start.replace('T',' ')+' 至 '+d.end.replace('T',' ')+'（北京时间）';
    if(remind&&item){
      if(confirm('添加「'+label(item)+'」的余量提醒？\n'+range+'\n只通知，不会自动提交。'))await change({...times,op:'add',id:remind});
      return;
    }
    const targets=d.targets.map(x=>x.sectionKey),source=groups.selected.find(x=>x.sectionKey===d.source);
    if(!targets.length||d.key!==current.watchKey||d.source&&!source||
       d.targets.some(x=>!groups.available.some(row=>row.sectionKey===x.sectionKey&&label(row)===label(x)))){
      message('教学班已变化，请重新选择');return;
    }
    const risk=source?'先自动退掉「'+label(source)+'」，再选入目标课。不能保证选入或恢复原课。':'直接自动选入，不退课。';
    if(confirm('确认授权列表 '+slot+' 后台自动提交？\n'+range+'\n'+current.term+' · '+current.label+'\n按顺序只选一门\n'+d.targets.map((x,i)=>(i+1)+'. '+label(x)).join('\n')+'\n\n'+risk)){
      await change({...times,op:'auto',slot,id:targets[0],targets,source:d.source,confirmed:true});
    }
  }
  button.hidden=false;button.onclick=open;sync(meta.enrollment.watch);
  return {sync,update:draw};
}
`;
