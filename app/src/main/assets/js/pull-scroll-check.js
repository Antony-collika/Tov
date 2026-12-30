(function(){
  try{
    var root=document.scrollingElement||document.documentElement;
    if(root&&root.scrollTop>0)return 'scrolled';
    var vv=window.visualViewport;
    var px=(vv?vv.offsetLeft:0)+${fx}*(vv?vv.width:window.innerWidth);
    var py=(vv?vv.offsetTop:0)+${fy}*(vv?vv.height:window.innerHeight);
    var el=document.elementFromPoint(px,py);
    while(el&&el!==document.body&&el!==document.documentElement){
      var style=window.getComputedStyle(el);
      var overscroll=(style.overscrollBehaviorY||style.overscrollBehavior||'').toLowerCase();
      var scrollable=el.scrollHeight>el.clientHeight+1&&
        (style.overflowY==='auto'||style.overflowY==='scroll');
      if(scrollable&&el.scrollTop>0)return 'nested-scrolled';
      if(scrollable&&(overscroll==='contain'||overscroll==='none'))return 'nested-contained';
      el=el.parentElement||(el.getRootNode&&el.getRootNode().host)||null;
    }
    var docStyle=window.getComputedStyle(document.documentElement);
    var bodyStyle=document.body?window.getComputedStyle(document.body):null;
    var pageOverscroll=((bodyStyle&&(bodyStyle.overscrollBehaviorY||bodyStyle.overscrollBehavior))||
      docStyle.overscrollBehaviorY||docStyle.overscrollBehavior||'').toLowerCase();
    if(pageOverscroll==='contain'||pageOverscroll==='none')return 'page-contained';
    return 'top';
  }catch(e){return 'unknown';}
})()
