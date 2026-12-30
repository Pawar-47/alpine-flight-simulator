package alpine.flight

import android.opengl.GLES30.*
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.*

class Scene : GLSurfaceView.Renderer {
    data class Info(val speed:Int,val alt:Int,val power:Float,val state:String,val z:Double)
    @Volatile var info=Info(234,180,.6f,"",0.0)
    var flight=Flight()
    @Volatile var last=0L
    @Volatile var thermal=0
    private var yaw=0.0
    private var tilt=0.0
    private var spin=0f
    private var time=0f
    private var quality=1f
    private var average=.0167
    private var sample=0
    private val wake=Array(96){FloatArray(7)}
    private var head=0
    private var emitted=-1f
    private var wakeCount=0
    fun restart(){
        flight=Flight();last=0L;yaw=0.0;tilt=0.0;spin=0f;time=0f;emitted=-1f;head=0;wakeCount=0
        wake.forEach { it.fill(0f) }
    }
    fun togglePause(){flight.pause();last=0L}
    fun pauseIfFlying(){if(flight.state.isEmpty()) togglePause()}
    private val projection=FloatArray(16)
    private val view=FloatArray(16)
    private val vp=FloatArray(16)
    private val model=FloatArray(16)
    private val plane=FloatArray(16)
    private val buffers=IntArray(11)
    private val counts=IntArray(11)
    private val vao=IntArray(1)
    private var program=0
    private var shadowProgram=0
    private var transform=0
    private var camera=0
    private var eye=0
    private var clock=0
    private var kind=0
    private var detail=0
    private var velocity=0
    private var uLightVP=0
    private var shadowMap=0
    private var shadows=0
    private var texel=0
    private var sModel=0
    private var sKind=0
    private var sLightVP=0
    private var trees=0
    private var surfaceW=1
    private var surfaceH=1
    private val lightVP=FloatArray(16)
    private val lightView=FloatArray(16)
    private val lightProj=FloatArray(16)
    private val shadowFbo=IntArray(1)
    private val shadowTex=IntArray(1)
    private val shadowColor=IntArray(1)
    private val shadowSize=1024
    private val sceneFbo=IntArray(1)
    private val sceneTex=IntArray(1)
    private val sceneDepth=IntArray(1)
    private var sceneW=0
    private var sceneH=0
    private var shadowReady=false
    private val trail=ByteBuffer.allocateDirect(96*12*24).order(ByteOrder.nativeOrder()).asFloatBuffer()

    override fun onSurfaceCreated(gl:GL10?,config:EGLConfig?){
        sceneFbo[0]=0;sceneTex[0]=0;sceneDepth[0]=0;sceneW=0;sceneH=0
        val ok=IntArray(1)
        program=glCreateProgram()
        fun attach(type:Int,source:String){
            val shader=glCreateShader(type)
            glShaderSource(shader,source);glCompileShader(shader)
            glGetShaderiv(shader,GL_COMPILE_STATUS,ok,0)
            check(ok[0]!=0){glGetShaderInfoLog(shader)}
            glAttachShader(program,shader);glDeleteShader(shader)
        }
        attach(GL_VERTEX_SHADER,"""#version 300 es
        precision highp float;
        precision highp int;
        layout(location=0) in vec3 pos;
        layout(location=1) in vec3 tint;
        layout(location=2) in vec4 root;
        uniform mat4 vp,model,lightVP;
        uniform int kind;
        uniform vec3 eye;
        uniform float detail;
        out vec3 color,world,local;
        out vec4 lightPos;
        void main(){
          vec3 p=pos;
          if(kind==5){
            p=root.xyz+pos*root.w;
            if(distance((model*vec4(root.xyz,1.)).xyz,eye)>900.+detail*1800.)p=root.xyz;
          }
          world=(model*vec4(p,1.)).xyz;
          lightPos=lightVP*vec4(world,1.);
          local=pos;color=tint;
          gl_Position=vp*vec4(world,1.);
          if(kind==6)gl_Position.z=gl_Position.w*.999999;
        }
        """)
        attach(GL_FRAGMENT_SHADER,"""#version 300 es
        precision highp float;
        precision highp int;
        in vec3 color,world,local;
        in vec4 lightPos;
        uniform vec3 eye,velocity;
        uniform float clock,detail,texel;
        uniform int kind;
        uniform highp sampler2D shadowMap;
        uniform bool shadows;
        out vec4 pixel;
        const vec3 sun=vec3(.329,.143,-.9335);
        float sunShadow(vec3 n){
          if(!shadows)return 1.;
          vec3 p=lightPos.xyz/lightPos.w*.5+.5;
          if(p.x<.002||p.x>.998||p.y<.002||p.y>.998||p.z>1.)return 1.;
          float bias=.00045+.0017*(1.-max(dot(n,sun),0.));
          float s=0.;
          s+=step(p.z-bias,texture(shadowMap,p.xy+vec2(-.75,-.75)*texel).r);
          s+=step(p.z-bias,texture(shadowMap,p.xy+vec2(.75,-.75)*texel).r);
          s+=step(p.z-bias,texture(shadowMap,p.xy+vec2(-.75,.75)*texel).r);
          s+=step(p.z-bias,texture(shadowMap,p.xy+vec2(.75,.75)*texel).r);
          return s*.25;
        }
        float hash(vec3 p){p=fract(p*.1031);p+=dot(p,p.yzx+33.33);return fract((p.x+p.y)*p.z);}
        float noise(vec3 p){
          vec3 a=floor(p),b=fract(p);b=b*b*(3.-2.*b);
          vec3 x=vec3(1.,0.,0.);
          vec3 y=x.yxz;
          vec3 z=x.yzx;
          return mix(mix(mix(hash(a),hash(a+x),b.x),mix(hash(a+y),hash(a+x+y),b.x),b.y),
            mix(mix(hash(a+z),hash(a+x+z),b.x),mix(hash(a+y+z),hash(a+x+y+z),b.x),b.y),b.z);
        }
        vec3 sky(vec3 r){
          float s=max(dot(r,sun),0.);
          return mix(vec3(1.,.76,.61),vec3(.18,.42,.82),smoothstep(-.05,.55,r.y))+
            vec3(1.,.52,.18)*(pow(s,22.)*.48+pow(s,380.)*.95+pow(s,9500.)*5.);
        }
        vec3 air(vec3 c,vec3 r,float dist){
          float T=1.;vec3 light=vec3(0.);
          int steps=int(2.5+3.5*detail);
          float ds=min(dist,5800.)/float(steps);
          float phase=pow(max(dot(r,sun),0.),12.);
          for(int i=0;i<6;i++){
            if(i>=steps || T<.025)break;
            vec3 p=eye+r*(float(i)+.5)*ds;
            float low=exp(-abs(p.y-80.)*.009);
            float layer=smoothstep(600.,900.,p.y)*(1.-smoothstep(980.,1450.,p.y));
            float n=noise(p*vec3(.0022,.007,.0022)+vec3(clock*.009,0,0));
            float cloud=layer*smoothstep(.48,.73,n);
            float density=.00009+low*(.00015+.0009*smoothstep(.43,.8,n))+cloud*.005;
            float a=1.-exp(-density*ds);
            float shade=.32+.68*n;
            light+=T*a*(vec3(.48,.59,.78)+vec3(.58,.37,.19)*shade*(.55+phase));T*=1.-a;
          }
          return c*T+light;
        }
        vec3 rock(vec3 p,vec3 n){
          float grain=noise(p*.07)*.55+noise(p*.43)*.3+noise(p*1.9)*.15;
          float slope=smoothstep(.52,.88,n.y+grain*.12);
          vec3 base=mix(vec3(.32,.275,.24),vec3(.115,.232,.078),slope*(1.-smoothstep(260.,650.,p.y)));
          base=mix(base,vec3(.92,.95,1.),smoothstep(670.,880.,p.y+grain*200.-(1.-n.y)*400.));
          return base*(.54+grain*.92);
        }
        void main(){
          vec3 r=normalize(world-eye);float dist=length(world-eye);
          vec3 n=normalize(cross(dFdx(world),dFdy(world)));
          vec3 c=color;float alpha=1.;
          if(kind==6){ c=sky(r);dist=5800.; }
          else if(kind==7){pixel=vec4(1.,.96,.92,color.r*(1.-abs(2.*color.g-1.)));return;}
          else if(kind==9){
            float flow=fract(color.g*7.-clock*2.3+sin(color.r*6.28)*.045);
            float foam=smoothstep(.08,.28,flow)*(1.-smoothstep(.58,.9,flow));
            vec3 water=mix(vec3(.28,.55,.68),vec3(.94,.98,1.),.22+foam*.72);
            water*=.7+.35*color.r;
            pixel=vec4(pow(water,vec3(.83)),(.58+.32*foam)*(1.-smoothstep(.86,1.,color.g)));return;
          }
          else if(kind==10){
            vec2 uv=world.xz;
            float ripple=noise(vec3(uv*.16,clock*.36));
            n=normalize(vec3(.048*sin(uv.y*.4+clock)+.065*(ripple-.5),1.,.05*cos(uv.x*.52+clock*.78)));
            vec3 refl=reflect(r,n);float fres=.035+.965*pow(1.-clamp(-dot(r,n),0.,1.),5.);
            float glint=pow(max(dot(refl,sun),0.),480.);
            float gx=world.x*.0005113;
            float gz=world.z*.0005113+3.14159265;
            float d=abs(sin((gx-.075*sin(5.*gz)-.035*sin(11.*gz))*.5))*3900.;
            float shore=1.-smoothstep(380.,560.,d);
            float foam=shore*(.45+.55*smoothstep(.42,.78,ripple+sin(world.x*.23+world.z*.29+clock*2.)*.2));
            vec3 deep=mix(vec3(.018,.13,.21),vec3(.035,.23,.30),ripple);
            vec3 rc=sky(refl);
            float ridge=1.-smoothstep(.02,.2,refl.y);
            rc=mix(rc,vec3(.12,.24,.2)+vec3(.42,.32,.22)*(1.-clamp(refl.y,0.,1.)),ridge*.72);
            c=mix(deep,rc,fres*.82)+glint*vec3(1.,.69,.32);
            c=mix(c,vec3(.88,.95,1.),foam*.82);
            alpha=mix(.72,.95,smoothstep(390.,780.,d));alpha=max(alpha,foam*.9);
          }
          else{
            float rough=.78;
            if(kind==0){
              vec3 delta=velocity*.014*(1.-smoothstep(5.,350.,dist));
              c=rock(world,n);
              if(length(delta)>.12)c=(c*2.+rock(world+delta,n)+rock(world-delta,n))*.25;
            }else if(kind==5){
              c*=.64+.68*noise(world*1.8);
              if(color.g>color.r)c+=vec3(.035,.07,.008)*max(0.,dot(r,sun));
            }else{
              rough=.29;
              if(color.b>color.r*1.6){c=mix(c,sky(reflect(r,n)),.52);rough=.12;}
              else if(color.r>.7){
                float seam=abs(fract(local.x*1.2+.5)-.5);
                if(abs(local.x)>.75)c*=.68+.32*smoothstep(.002,.012,seam);
                else{
                  float ring=abs(fract(local.z*1.45+.5)-.5);
                  c*=.82+.18*smoothstep(.006,.028,ring);
                }
              }
            }
            float nl=max(dot(n,sun),0.);
            float vis=sunShadow(n);
            float ao=kind==5?smoothstep(-.25,.6,local.y):(kind==0?mix(.58,1.,clamp(n.y,0.,1.)):1.);
            vec3 bounce=mix(vec3(.22,.19,.15),vec3(.53,.63,.8),n.y*.5+.5);
            float spec=pow(max(dot(reflect(r,n),sun),0.),2./(rough*rough));
            c=c*(bounce*(.65+.35*ao)+vec3(1.24,.87,.55)*nl*vis)+spec*vis*(1.-rough)*vec3(1.,.78,.49);
          }
          if(kind==0||kind==5||kind==6||kind==10)c=air(c,r,dist);
          pixel=vec4(pow(max(c,vec3(0.)),vec3(.83)),alpha);
        }
        """)
        glLinkProgram(program);glGetProgramiv(program,GL_LINK_STATUS,ok,0)
        check(ok[0]!=0){glGetProgramInfoLog(program)}
        glUseProgram(program)
        fun uniform(name:String)=glGetUniformLocation(program,name)
        transform=uniform("model");camera=uniform("vp");eye=uniform("eye");clock=uniform("clock")
        kind=uniform("kind");detail=uniform("detail");velocity=uniform("velocity")
        uLightVP=uniform("lightVP");shadowMap=uniform("shadowMap");shadows=uniform("shadows");texel=uniform("texel")

        val shadow=glCreateProgram()
        fun sAttach(type:Int,source:String){
            val shader=glCreateShader(type)
            glShaderSource(shader,source);glCompileShader(shader)
            glGetShaderiv(shader,GL_COMPILE_STATUS,ok,0)
            check(ok[0]!=0){glGetShaderInfoLog(shader)}
            glAttachShader(shadow,shader);glDeleteShader(shader)
        }
        sAttach(GL_VERTEX_SHADER,"""#version 300 es
        precision highp float;
        layout(location=0) in vec3 pos;
        layout(location=1) in vec3 tint;
        layout(location=2) in vec4 root;
        uniform mat4 lightVP,model;
        uniform int kind;
        void main(){
          vec3 p=pos;
          if(kind==5)p=root.xyz+pos*root.w;
          gl_Position=lightVP*model*vec4(p,1.);
        }
        """)
        sAttach(GL_FRAGMENT_SHADER,"""#version 300 es
        precision mediump float;
        out vec4 pixel;
        void main(){pixel=vec4(1.);}
        """)
        glLinkProgram(shadow);glGetProgramiv(shadow,GL_LINK_STATUS,ok,0)
        check(ok[0]!=0){glGetProgramInfoLog(shadow)}
        shadowProgram=shadow
        sLightVP=glGetUniformLocation(shadow,"lightVP")
        sModel=glGetUniformLocation(shadow,"model")
        sKind=glGetUniformLocation(shadow,"kind")

        glGenFramebuffers(1,shadowFbo,0);glBindFramebuffer(GL_FRAMEBUFFER,shadowFbo[0])
        glGenTextures(1,shadowTex,0);glBindTexture(GL_TEXTURE_2D,shadowTex[0])
        glTexImage2D(GL_TEXTURE_2D,0,GL_DEPTH_COMPONENT24,shadowSize,shadowSize,0,GL_DEPTH_COMPONENT,GL_UNSIGNED_INT,null)
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST)
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST)
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE)
        glFramebufferTexture2D(GL_FRAMEBUFFER,GL_DEPTH_ATTACHMENT,GL_TEXTURE_2D,shadowTex[0],0)
        glGenRenderbuffers(1,shadowColor,0);glBindRenderbuffer(GL_RENDERBUFFER,shadowColor[0])
        glRenderbufferStorage(GL_RENDERBUFFER,GL_RGBA8,shadowSize,shadowSize)
        glFramebufferRenderbuffer(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_RENDERBUFFER,shadowColor[0])
        glDrawBuffers(1,intArrayOf(GL_COLOR_ATTACHMENT0),0)
        shadowReady=glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE
        glBindFramebuffer(GL_FRAMEBUFFER,0)
        glClearColor(0f,0f,0f,1f)
        glEnable(GL_DEPTH_TEST);glGenBuffers(buffers.size,buffers,0);glGenVertexArrays(1,vao,0);glBindVertexArray(vao[0])
        val data=ByteBuffer.allocateDirect((Valley.size*Valley.size*6+12)*24).order(ByteOrder.nativeOrder()).asFloatBuffer()
        fun vertex(x:Float,y:Float,z:Float,c:Int){
            data.put(x).put(y).put(z).put(if(c<0) -1f else (c shr 16)/255f).put((c shr 8 and 255)/255f).put((c and 255)/255f)
        }
        fun upload(i:Int){
            counts[i]=data.position()/6;data.flip();glBindBuffer(GL_ARRAY_BUFFER,buffers[i]);glBufferData(GL_ARRAY_BUFFER,data.remaining()*4,data,GL_STATIC_DRAW);data.clear()
        }
        fun land(i:Int,j:Int)=vertex((i-128)*48f,Valley.node(i,j),(j-128)*48f,-1)
        for(i in 0..255)for(j in 0..255){
            land(i,j);land(i,j+1);land(i+1,j);land(i+1,j);land(i,j+1);land(i+1,j+1)
        }
        upload(0)
        fun lake(i:Int,j:Int)=vertex(i*6144f,0f,j*6144f,0x26779d)
        lake(-1,-1);lake(-1,1);lake(1,-1);lake(-1,1);lake(1,1);lake(1,-1);upload(10)
        val red=0xf31331;val white=0xf8faff;val dark=0x192333
        fun shell(x:Float,y:Float,z:Float,w:Float,h:Float,l:Float,c:Int,taper:Float=0f){
            fun p(i:Int,j:Int){
                val a=i*PI/18;val b=j*PI/32;val radius=(sin(a)*(1-taper*cos(a))).toFloat()
                vertex(x+w*radius*cos(b).toFloat(),y+h*radius*sin(b).toFloat(),z+l*cos(a).toFloat(),c)
            }
            for(i in 0..17)for(j in 0..63){p(i,j);p(i+1,j);p(i,j+1);p(i,j+1);p(i+1,j);p(i+1,j+1)}
        }
        fun foil(start:Float,end:Float,z:Float,chord:Float,y:Float,c:Int){
            for(side in listOf(-1f,1f)){
                fun p(d:Float,j:Int){
                    val a=j*PI/16;val f=1f-.058f*d
                    vertex(side*d,y+.034f*d+.105f*chord*f*sin(a).toFloat(),z+.055f*d+chord*f*cos(a).toFloat(),c)
                }
                for(j in 0..31){p(start,j);p(end,j);p(start,j+1);p(start,j+1);p(end,j);p(end,j+1)}
                for(j in 0..31){p(end,j);p(end,j+1);p(end,0)}
            }
        }
        shell(0f,0f,.32f,.59f,.595f,3.89f,white,.53f)
        shell(0f,.5f,-.81f,.512f,.56f,1.44f,0x142944,.24f)
        shell(0f,.5f,-.72f,.53f,.58f,.05f,white)
        shell(0f,.1f,2.54f,.235f,.34f,1.6f,red,.38f)
        shell(0f,.71f,3.42f,.078f,1.06f,.57f,red)
        foil(.32f,1.29f,-.52f,.92f,-.2f,red);foil(1.29f,5.05f,-.52f,.92f,-.2f,white);foil(5.05f,5.85f,-.52f,.92f,-.2f,red)
        foil(.08f,2.54f,3.04f,.47f,.11f,red)
        for(side in listOf(-1f,1f)){
            shell(side*1.32f,-.63f,-.33f,.052f,.56f,.07f,0xbfc5cb)
            shell(side*1.32f,-1.14f,-.33f,.116f,.29f,.29f,dark)
            shell(side*1.32f,-1.14f,-.33f,.126f,.13f,.13f,0xa8b0bd)
            shell(side*.51f,.02f,-.6f,.13f,.065f,1.98f,red)
        }
        shell(0f,-.33f,3.45f,.07f,.17f,.17f,dark)
        shell(0f,0f,-3.45f,.26f,.26f,.39f,red);upload(1)
        shell(0f,0f,0f,.087f,1.48f,.04f,dark);upload(2)
        foil(3.12f,5.04f,.07f,.14f,-.19f,white);upload(3)
        foil(.2f,2.4f,.07f,.12f,.13f,red);upload(4)
        // One low-poly pine mesh, with roots and scale supplied per instance.
        fun cone(base:Float,radius:Float,height:Float,c:Int){
            for(j in 0..5){
                fun rim(k:Int){val a=k*2*PI/6;vertex(radius*cos(a).toFloat(),base,radius*sin(a).toFloat(),c)}
                rim(j);rim(j+1);vertex(0f,base+height,0f,c)
            }
        }
        cone(-.06f,.04f,.55f,0x583920)
        for(i in 0..2)cone(.10f+i*.16f,.22f-i*.05f,.46f-i*.04f,if(i%2==0)0x214920 else 0x305b2a)
        upload(5)
        shell(0f,0f,0f,4000f,4000f,4000f,white);upload(6)
        val random=java.util.Random(37)
        repeat(80000){
            val x=random.nextFloat()*3000-1500;val z=random.nextFloat()*12288-6144
            val h=Valley.ground(x.toDouble(),z.toDouble()).toFloat()
            if(h in 3f..440f && abs(Valley.ground(x+4.0,z.toDouble())-h)<3.4)data.put(x).put(h).put(z).put(8+random.nextFloat()*19)
        }
        trees=data.position()/4;upload(8)
        fun fall(zSite:Float,side:Float){
            var shore=0f
            for(i in 1..700){val tx=side*i*6f;if(Valley.ground(tx.toDouble(),zSite.toDouble())>0.0){shore=tx;break}}
            if(shore==0f)return
            var waterX=shore
            for(i in 1..90){val tx=shore-side*i*2f;if(Valley.ground(tx.toDouble(),zSite.toDouble())<=0.0){waterX=tx;break}}
            fun point(t:Float,across:Float):FloatArray{
                val x=shore+side*170f*(1f-t)+(waterX-shore)*t
                val z=zSite+(sin(t*4.2)*6.0).toFloat()
                return floatArrayOf(x,Valley.ground(x.toDouble(),z.toDouble()).coerceAtLeast(0.0).toFloat()+1.2f,z+across*(4f+6f*t))
            }
            fun emit(p:FloatArray,across:Float,t:Float){
                val uv=((across.coerceIn(0f,1f)*255).roundToInt() shl 16) or
                    ((t.coerceIn(0f,1f)*255).roundToInt() shl 8) or 128
                vertex(p[0],p[1],p[2],uv)
            }
            val rows=20
            for(r in 0 until rows){
                val t0=r/rows.toFloat();val t1=(r+1)/rows.toFloat()
                val a=point(t0,0f);val b=point(t0,1f);val c=point(t1,0f);val d=point(t1,1f)
                emit(a,0f,t0);emit(b,1f,t0);emit(c,0f,t1)
                emit(c,0f,t1);emit(b,1f,t0);emit(d,1f,t1)
            }
        }
        fall(-900f,-1f);fall(1450f,1f);fall(-2600f,1f);upload(9)
        last=0L
    }
    private fun ensureSceneTarget(w:Int,h:Int){
        if(w==sceneW && h==sceneH)return
        sceneW=w;sceneH=h
        if(sceneFbo[0]==0){
            glGenFramebuffers(1,sceneFbo,0);glGenTextures(1,sceneTex,0);glGenRenderbuffers(1,sceneDepth,0)
        }
        glBindTexture(GL_TEXTURE_2D,sceneTex[0])
        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA8,w,h,0,GL_RGBA,GL_UNSIGNED_BYTE,null)
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE)
        glBindRenderbuffer(GL_RENDERBUFFER,sceneDepth[0])
        glRenderbufferStorage(GL_RENDERBUFFER,GL_DEPTH_COMPONENT24,w,h)
        glBindFramebuffer(GL_FRAMEBUFFER,sceneFbo[0])
        glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,sceneTex[0],0)
        glFramebufferRenderbuffer(GL_FRAMEBUFFER,GL_DEPTH_ATTACHMENT,GL_RENDERBUFFER,sceneDepth[0])
        glDrawBuffers(1,intArrayOf(GL_COLOR_ATTACHMENT0),0)
        glBindFramebuffer(GL_FRAMEBUFFER,0)
    }

    override fun onSurfaceChanged(gl:GL10?,width:Int,height:Int){
        surfaceW=width;surfaceH=height
        glViewport(0,0,width,height);Matrix.perspectiveM(projection,0,47f,width.toFloat()/height.coerceAtLeast(1),.5f,5900f)
        glUseProgram(program);glUniform1i(shadowMap,0);glUniform1f(texel,1f/shadowSize)
    }
    private fun draw(i:Int){
        glBindBuffer(GL_ARRAY_BUFFER,buffers[i]);glUniformMatrix4fv(transform,1,false,model,0);glUniform1i(kind,i)
        for(k in 0..1){glEnableVertexAttribArray(k);glVertexAttribPointer(k,3,GL_FLOAT,false,24,k*12)}
        if(i==5){
            glBindBuffer(GL_ARRAY_BUFFER,buffers[8]);glEnableVertexAttribArray(2);glVertexAttribPointer(2,4,GL_FLOAT,false,16,0);glVertexAttribDivisor(2,1)
            glDrawArraysInstanced(GL_TRIANGLES,0,counts[i],(trees*quality).toInt());glDisableVertexAttribArray(2)
        }else glDrawArrays(GL_TRIANGLES,0,counts[i])
    }
    private fun vapor(f:Flight){
        if(plane[15]!=0f && time-emitted>.034f && f.state.isEmpty()){
            val a=wake[head];head=(head+1)%wake.size;emitted=time
            for(k in 0..2){a[k]=plane[12+k]-5.85f*plane[k];a[k+3]=plane[12+k]+5.85f*plane[k]}
            a[6]=time
            wakeCount=min(wakeCount+1,wake.size)
        }
        val strength=((f.speed-39)/30).coerceIn(0.0,1.0)*(1-f.y/1700).coerceIn(0.0,1.0)*(.56+abs(f.bank)*.4)
        trail.clear()
        for(s in 0 until wakeCount-1){
            val a=wake[(head-wakeCount+s+wake.size*2)%wake.size]
            val b=wake[(head-wakeCount+s+1+wake.size*2)%wake.size]
            if(a[6]<=0 || b[6]<=0 || time-a[6]>2.6f)continue
            for(k in 0..3 step 3){
                fun p(v:FloatArray,side:Float){
                    val age=time-v[6];val w=side*(.06f+age*.52f)
                    trail.put(v[k]+w*view[0]).put(v[k+1]+w*view[4]-age*.38f).put(v[k+2]+w*view[8])
                        .put((strength*(1-age/2.6)).toFloat()).put(if(side<0)0f else 1f).put(0f)
                }
                p(a,-1f);p(b,-1f);p(a,1f);p(a,1f);p(b,-1f);p(b,1f)
            }
        }
        counts[7]=trail.position()/6;trail.flip();glBindBuffer(GL_ARRAY_BUFFER,buffers[7]);glBufferData(GL_ARRAY_BUFFER,trail.remaining()*4,trail,GL_STREAM_DRAW)
        Matrix.setIdentityM(model,0);glEnable(GL_BLEND);glBlendFuncSeparate(GL_SRC_ALPHA,GL_ONE_MINUS_SRC_ALPHA,GL_ONE,GL_ONE_MINUS_SRC_ALPHA);glDepthMask(false);draw(7);glDepthMask(true);glDisable(GL_BLEND)
    }
    override fun onDrawFrame(gl:GL10?){
        val now=System.nanoTime();val f=flight;val previous=last;last=now
        val dt=if(previous==0L||f.state.isNotEmpty())0.0 else ((now-previous)*1e-9).coerceIn(0.0,.1)
        if(dt>0){
            average+=(dt-average)*.045
            if(++sample>=90){
                sample=0
                val step=when{
                    thermal>=3 -> -.16f
                    thermal>=2 -> -.08f
                    average>.020 -> -.1f
                    average<.0172 -> .05f
                    else -> 0f
                }
                quality=(quality+step).coerceIn(.3f,1f)
            }
        }
        f.advance(dt);time+=dt.toFloat();spin=(spin+dt.toFloat()*(3900+11100*f.power.toFloat()))%360f
        yaw+=(f.heading-yaw)*(1-exp(-7*dt));tilt+=(f.path-tilt)*(1-exp(-5*dt))
        val x=f.x.toFloat();val y=f.y.toFloat();val z=f.z.toFloat()
        val ex=x-17*sin(yaw).toFloat();val ez=z+17*cos(yaw).toFloat()
        val shake=.022f*sin(time*64)*abs(f.power-.6).toFloat()
        val ey=max(y+4.3f-15*sin(tilt).toFloat()+shake,max(0.0,Valley.ground(ex.toDouble(),ez.toDouble())).toFloat()+2)
        Matrix.setLookAtM(view,0,ex,ey,ez,x,y+1.65f,z,0f,1f,0f);Matrix.multiplyMM(vp,0,projection,0,view,0)
        Matrix.setIdentityM(plane,0);Matrix.translateM(plane,0,x,y,z)
        Matrix.rotateM(plane,0,Math.toDegrees(-f.heading).toFloat(),0f,1f,0f)
        Matrix.rotateM(plane,0,Math.toDegrees(f.path).toFloat(),1f,0f,0f)
        Matrix.rotateM(plane,0,Math.toDegrees(-f.bank).toFloat(),0f,0f,1f)
        val fx=sin(yaw).toFloat();val fz=-cos(yaw).toFloat()
        val lx=ex+fx*420f;val ly=max(0f,y-60f);val lz=ez+fz*420f
        Matrix.setLookAtM(lightView,0,lx+.329f*2800f,ly+.143f*2800f,lz-.9335f*2800f,lx,ly,lz,0f,1f,0f)
        Matrix.orthoM(lightProj,0,-1050f,1050f,-1050f,1050f,1f,6000f)
        Matrix.multiplyMM(lightVP,0,lightProj,0,lightView,0)
        val renderScale=.55f+.45f*quality
        ensureSceneTarget((surfaceW*renderScale).toInt().coerceAtLeast(1),(surfaceH*renderScale).toInt().coerceAtLeast(1))
        val i0=floor((ex-6000)/12288+.5).toInt();val i1=floor((ex+6000)/12288+.5).toInt()
        val j0=floor((ez-6000)/12288+.5).toInt();val j1=floor((ez+6000)/12288+.5).toInt()

        if(shadowReady){
            glBindFramebuffer(GL_FRAMEBUFFER,shadowFbo[0]);glViewport(0,0,shadowSize,shadowSize);glClear(GL_DEPTH_BUFFER_BIT)
            glUseProgram(shadowProgram);glUniformMatrix4fv(sLightVP,1,false,lightVP,0)
            fun shadowDraw(i:Int,instances:Int=0){
                glBindBuffer(GL_ARRAY_BUFFER,buffers[i]);glUniformMatrix4fv(sModel,1,false,model,0);glUniform1i(sKind,i)
                for(k in 0..1){glEnableVertexAttribArray(k);glVertexAttribPointer(k,3,GL_FLOAT,false,24,k*12)}
                if(instances>0){
                    glBindBuffer(GL_ARRAY_BUFFER,buffers[8]);glEnableVertexAttribArray(2);glVertexAttribPointer(2,4,GL_FLOAT,false,16,0);glVertexAttribDivisor(2,1)
                    glDrawArraysInstanced(GL_TRIANGLES,0,counts[i],instances);glDisableVertexAttribArray(2)
                }else glDrawArrays(GL_TRIANGLES,0,counts[i])
            }
            for(i in i0..i1)for(j in j0..j1){
                if(abs(lx-i*12288f)<2400 && abs(lz-j*12288f)<2400){
                    Matrix.setIdentityM(model,0);Matrix.translateM(model,0,i*12288f,0f,j*12288f);shadowDraw(0)
                    if(abs(ex-i*12288f)<4300 && abs(ez-j*12288f)<9000)shadowDraw(5,(trees*quality*.6f).toInt())
                }
            }
            plane.copyInto(model);shadowDraw(1)
        }
        glBindFramebuffer(GL_FRAMEBUFFER,sceneFbo[0]);glViewport(0,0,sceneW,sceneH)
        glUseProgram(program);glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_2D,shadowTex[0])
        glUniform1i(shadowMap,0);glUniform1i(shadows,if(shadowReady)1 else 0);glUniform1f(texel,1f/shadowSize);glUniformMatrix4fv(uLightVP,1,false,lightVP,0)
        glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT);glUniformMatrix4fv(camera,1,false,vp,0);glUniform3f(eye,ex,ey,ez)
        glUniform1f(clock,time);glUniform1f(detail,quality)
        glUniform3f(velocity,(sin(f.heading)*f.speed).toFloat(),(sin(f.path)*f.speed).toFloat(),(-cos(f.heading)*f.speed).toFloat())
        Matrix.setIdentityM(model,0);Matrix.translateM(model,0,ex,ey,ez);glDepthMask(false);draw(6);glDepthMask(true)
        for(i in i0..i1)for(j in j0..j1){
            Matrix.setIdentityM(model,0);Matrix.translateM(model,0,i*12288f,0f,j*12288f);draw(0)
        }
        glEnable(GL_BLEND);glBlendFuncSeparate(GL_SRC_ALPHA,GL_ONE_MINUS_SRC_ALPHA,GL_ONE,GL_ONE_MINUS_SRC_ALPHA)
        for(i in i0..i1)for(j in j0..j1){
            Matrix.setIdentityM(model,0);Matrix.translateM(model,0,i*12288f,0f,j*12288f);draw(10)
        }
        glDisable(GL_BLEND)
        for(i in i0..i1)for(j in j0..j1){
            if(abs(ex-i*12288f)<4300 && abs(ez-j*12288f)<9000){
                Matrix.setIdentityM(model,0);Matrix.translateM(model,0,i*12288f,0f,j*12288f);draw(5)
            }
        }
        glEnable(GL_BLEND);glBlendFuncSeparate(GL_SRC_ALPHA,GL_ONE_MINUS_SRC_ALPHA,GL_ONE,GL_ONE_MINUS_SRC_ALPHA);glDepthMask(false)
        for(i in i0..i1)for(j in j0..j1){
            if(abs(ex-i*12288f)<6500 && abs(ez-j*12288f)<6500){
                Matrix.setIdentityM(model,0);Matrix.translateM(model,0,i*12288f,0f,j*12288f);draw(9)
            }
        }
        glDepthMask(true);glDisable(GL_BLEND)
        plane.copyInto(model);draw(1)
        Matrix.translateM(model,0,0f,0f,-3.68f);Matrix.rotateM(model,0,spin,0f,0f,1f);draw(2)
        plane.copyInto(model);Matrix.translateM(model,0,0f,0f,.23f);Matrix.rotateM(model,0,(-18*f.roll).toFloat(),1f,0f,0f);draw(3)
        plane.copyInto(model);Matrix.translateM(model,0,0f,0f,3.41f);Matrix.rotateM(model,0,(-20*f.pitch).toFloat(),1f,0f,0f);draw(4)
        vapor(f)
        glBindFramebuffer(GL_READ_FRAMEBUFFER,sceneFbo[0]);glReadBuffer(GL_COLOR_ATTACHMENT0)
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER,0)
        glBlitFramebuffer(0,0,sceneW,sceneH,0,0,surfaceW,surfaceH,GL_COLOR_BUFFER_BIT,GL_LINEAR)
        glBindFramebuffer(GL_FRAMEBUFFER,0)
        info=Info((f.speed*3.6).roundToInt(),y.roundToInt().coerceAtLeast(0),f.power.toFloat(),f.state,f.z)
    }
}
