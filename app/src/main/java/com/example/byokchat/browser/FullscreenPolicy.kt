package com.example.byokchat.browser

enum class FullscreenOrientation { UNSPECIFIED, LANDSCAPE, PORTRAIT }

enum class DeviceOrientation { PORTRAIT, LANDSCAPE, UNKNOWN }

data class FullscreenProbe(
    val kind: String = "none",
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val playing: Boolean = false,
    val ended: Boolean = false,
    val requested: Boolean = false,
) {
    val isVideo: Boolean get() = kind == "video"
    val isPlayingVideo: Boolean get() = isVideo && playing && !ended
}

object FullscreenPolicy {
    enum class RotationAction { NONE, ENTER, EXIT }

    fun orientationForProbe(
        probe: FullscreenProbe,
        autoByRotation: Boolean,
        agentDrivingTab: Boolean,
    ): FullscreenOrientation {
        if (autoByRotation || agentDrivingTab) {
            return FullscreenOrientation.UNSPECIFIED
        }
        if (!probe.isVideo) return FullscreenOrientation.UNSPECIFIED
        if (probe.videoWidth <= 0 || probe.videoHeight <= 0) {
            return FullscreenOrientation.LANDSCAPE
        }
        val ratio = probe.videoWidth.toDouble() / probe.videoHeight.toDouble()
        return when {
            ratio > 1.05 -> FullscreenOrientation.LANDSCAPE
            ratio < 0.95 -> FullscreenOrientation.PORTRAIT
            else -> FullscreenOrientation.UNSPECIFIED
        }
    }

    fun rotationAction(
        previous: DeviceOrientation?,
        current: DeviceOrientation,
        fullscreenActive: Boolean,
        immersiveActive: Boolean,
        autoByRotation: Boolean,
        agentDrivingViewedTab: Boolean,
    ): RotationAction = when {
        previous == DeviceOrientation.PORTRAIT &&
            current == DeviceOrientation.LANDSCAPE &&
            !fullscreenActive && !immersiveActive &&
            !agentDrivingViewedTab -> RotationAction.ENTER
        previous == DeviceOrientation.LANDSCAPE &&
            current == DeviceOrientation.PORTRAIT &&
            (immersiveActive || (fullscreenActive && autoByRotation)) ->
            RotationAction.EXIT
        else -> RotationAction.NONE
    }

    fun shouldExitAutoFullscreen(probe: FullscreenProbe): Boolean =
        !probe.isVideo || probe.ended

    fun parseProbe(raw: String): FullscreenProbe {
        fun stringField(name: String): String =
            Regex("\"$name\"\\s*:\\s*\"([^\"]*)\"").find(raw)
                ?.groupValues?.getOrNull(1) ?: ""
        fun intField(name: String): Int =
            Regex("\"$name\"\\s*:\\s*(-?\\d+)").find(raw)
                ?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        fun boolField(name: String): Boolean =
            Regex("\"$name\"\\s*:\\s*(true|false)").find(raw)
                ?.groupValues?.getOrNull(1) == "true"
        return FullscreenProbe(
            kind = stringField("kind").ifBlank { "none" },
            videoWidth = intField("w"),
            videoHeight = intField("h"),
            playing = boolField("playing"),
            ended = boolField("ended"),
            requested = boolField("requested"),
        )
    }

    const val PROBE_JS: String = """
        (function(){try{
          var fs=document.fullscreenElement||document.webkitFullscreenElement||null;
          var v=null;
          if(fs){v=(fs.tagName==='VIDEO')?fs:(fs.querySelector?fs.querySelector('video'):null);}
          if(fs&&!v)return JSON.stringify({kind:'other',w:0,h:0,playing:false,ended:false,requested:false});
          if(!v){
            var vs=document.querySelectorAll('video');
            var bestArea=0;
            for(var i=0;i<vs.length;i++){
              var c=vs[i];
              var r=c.getBoundingClientRect();
              if(r.width<40||r.height<40)continue;
              if(r.bottom<0||r.top>window.innerHeight)continue;
              var area=r.width*r.height;
              if(!c.paused&&!c.ended)area=area*4;
              if(area>bestArea){bestArea=area;v=c;}
            }
          }
          if(!v)return JSON.stringify({kind:fs?'other':'none',w:0,h:0,playing:false,ended:false,requested:false});
          return JSON.stringify({kind:'video',w:v.videoWidth||0,h:v.videoHeight||0,playing:!v.paused&&!v.ended,ended:!!v.ended,requested:false});
        }catch(e){return JSON.stringify({kind:'none',w:0,h:0,playing:false,ended:false,requested:false});}})()
    """

    const val REQUEST_ROTATION_FULLSCREEN_JS: String = """
        (function(){try{
          var vs=document.querySelectorAll('video');
          var v=null;var bestArea=0;
          for(var i=0;i<vs.length;i++){
            var c=vs[i];
            if(c.paused||c.ended)continue;
            var r=c.getBoundingClientRect();
            if(r.width<40||r.height<40)continue;
            if(r.bottom<0||r.top>window.innerHeight)continue;
            var area=r.width*r.height;
            if(area>bestArea){bestArea=area;v=c;}
          }
          if(!v)return JSON.stringify({kind:'none',w:0,h:0,playing:false,ended:false,requested:false});
          var target=v;
          var vr=v.getBoundingClientRect();
          var node=v.parentElement;
          while(node&&node!==document.body&&node!==document.documentElement){
            var nr=node.getBoundingClientRect();
            if(nr.width<=0||nr.height<=0)break;
            if(Math.abs(nr.width-vr.width)>vr.width*0.04)break;
            if(Math.abs(nr.height-vr.height)>vr.height*0.08)break;
            target=node;
            node=node.parentElement;
          }
          try{v.scrollIntoView({block:'start'});}catch(e4){}
          var requested=false;
          try{
            if(target.requestFullscreen){var p=target.requestFullscreen();if(p&&p.catch)p.catch(function(){});requested=true;}
            else if(target.webkitRequestFullscreen){target.webkitRequestFullscreen();requested=true;}
            else if(v.webkitEnterFullscreen){v.webkitEnterFullscreen();requested=true;}
          }catch(e2){requested=false;}
          return JSON.stringify({kind:'video',w:v.videoWidth||0,h:v.videoHeight||0,playing:true,ended:false,requested:requested});
        }catch(e){return JSON.stringify({kind:'none',w:0,h:0,playing:false,ended:false,requested:false});}})()
    """
}
