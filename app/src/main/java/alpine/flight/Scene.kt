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
    fun restart(){
        flight=Flight();last=0L;yaw=0.0;tilt=0.0;spin=0f;time=0f;emitted=-1f
        wake.forEach { it.fill(0f) }
    }
    fun togglePause(){flight.pause();last=0L}
    fun pauseIfFlying(){if(flight.state.isEmpty()) togglePause()}
    private val projection=FloatArray(16)
    private val view=FloatArray(16)
    private val vp=FloatArray(16)
    private val model=FloatArray(16)
    private val plane=FloatArray(16)
    private val buffers=IntArray(9)
    private val counts=IntArray(9)
    private val vao=IntArray(1)
    private var program=0
    private var transform=0
    private var camera=0
    private var eye=0
    private var clock=0
    private var kind=0
    private var detail=0
    private var velocity=0
    private var trees=0
    private val trail=ByteBuffer.allocateDirect(96*12*24).order(ByteOrder.nativeOrder()).asFloatBuffer()

    override fun onSurfaceCreated(gl:GL10?,config:EGLConfig?){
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
        uniform mat4 vp,model;
        uniform int kind;
        uniform vec3 eye;
        uniform float detail;
        out vec3 color,world,local;
        void main(){
          vec3 p=pos;
          if(kind==5){
            p=root.xyz+pos*root.w;
            if(distance((model*vec4(root.xyz,1.)).xyz,eye)>900.+detail*1800.)p=root.xyz;
          }
          world=(model*vec4(p,1.)).xyz;
          local=pos;color=tint;
          gl_Position=vp*vec4(world,1.);
          if(kind==6)gl_Position.z=gl_Position.w*.999999;
        }
        """)
        attach(GL_FRAGMENT_SHADER,"""#version 300 es
        precision highp float;
        precision highp int;
        in vec3 color,world,local;
        uniform vec3 eye,velocity;
        uniform float clock,detail;
        uniform int kind;
        out vec4 pixel;
        const vec3 sun=vec3(.329,.143,-.9335);
        float hash(vec3 p){p=fract(p*.1031);p+=dot(p,p.yzx+33.33);return fract((p.x+p.y)*p.z);}
        float noise(vec3 p){
          vec3 a=floor(p),b=fract(p);b=b*b*(3.-2.*b);
          vec3 x=vec3(1,0,0),y=x.yxz,z=x.yzx;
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
          int steps=int(5.+8.*detail);
          float ds=min(dist,5800.)/float(steps);
          float phase=pow(max(dot(r,sun),0.),12.);
          for(int i=0;i<13;i++){
            if(i>=steps || T<.025)break;
            vec3 p=eye+r*(float(i)+.5)*ds;
            float low=exp(-abs(p.y-80.)*.009);
            float layer=smoothstep(600.,900.,p.y)*(1.-smoothstep(980.,1450.,p.y));
            float n=noise(p*vec3(.002,.006,.002)+vec3(clock*.009,0,0));
            float cloud=layer*smoothstep(.47,.76,n+.14*noise(p*.012));
            float density=.000095+low*(.00015+.00085*smoothstep(.43,.8,n))+cloud*.006;
            float a=1.-exp(-density*ds);
            float shade=exp(-cloud*1.6*noise((p+sun*160.)*.004));
            light+=T*a*(vec3(.48,.59,.78)+vec3(.58,.37,.19)*shade*(.6+phase));T*=1.-a;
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
          else if(kind==7){pixel=vec4(1.,.96,.92,color.r*(1.-abs(color.g)));return;}
          else if(kind==0 && color.r>=0.){
            vec2 uv=world.xz;
            float ripple=noise(vec3(uv*.16,clock*.36));
            n=normalize(vec3(.048*sin(uv.y*.4+clock)+.065*(ripple-.5),1.,.05*cos(uv.x*.52+clock*.78)));
            vec3 refl=reflect(r,n);float fres=.035+.965*pow(1.-clamp(-dot(r,n),0.,1.),5.);
            float glint=pow(max(dot(refl,sun),0.),480.);
            c=mix(vec3(.025,.18,.26)*(.8+.32*ripple),sky(refl),fres*.8)+glint*vec3(1.,.69,.32);
          }else{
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
              }
            }
            float nl=max(dot(n,sun),0.);
            float ao=kind==5?smoothstep(-.25,.6,local.y):1.;
            vec3 bounce=mix(vec3(.22,.19,.15),vec3(.53,.63,.8),n.y*.5+.5);
            float spec=pow(max(dot(reflect(r,n),sun),0.),2./(rough*rough));
            c=c*(bounce*(.65+.35*ao)+vec3(1.24,.87,.55)*nl)+spec*(1.-rough)*vec3(1.,.78,.49);
          }
          if(kind==0||kind==5||kind==6)c=air(c,r,dist);
          pixel=vec4(pow(max(c,vec3(0.)),vec3(.83)),alpha);
        }
        """)
        glLinkProgram(program);glGetProgramiv(program,GL_LINK_STATUS,ok,0)
        check(ok[0]!=0){glGetProgramInfoLog(program)}
        glUseProgram(program)
        fun uniform(name:String)=glGetUniformLocation(program,name)
        transform=uniform("model");camera=uniform("vp");eye=uniform("eye");clock=uniform("clock")
        kind=uniform("kind");detail=uniform("detail");velocity=uniform("velocity")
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
        fun lake(i:Int,j:Int)=vertex(i*6144f,0f,j*6144f,0x26779d)
        lake(-1,-1);lake(-1,1);lake(1,-1);lake(-1,1);lake(1,1);lake(1,-1);upload(0)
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
        // One tree mesh, roots and scale supplied per instance.
        fun cone(base:Float,radius:Float,height:Float,c:Int){
            for(j in 0..8){
                fun rim(k:Int){val a=k*2*PI/9;vertex(radius*cos(a).toFloat(),base,radius*sin(a).toFloat(),c)}
                rim(j);rim(j+1);vertex(0f,base+height,0f,c)
            }
        }
        cone(-.07f,.046f,.9f,0x583920)
        for(i in 0..4)cone(.16f+i*.13f,.22f-i*.029f,.36f,if(i%2==0)0x214920 else 0x305b2a)
        upload(5)
        shell(0f,0f,0f,4000f,4000f,4000f,white);upload(6)
        val random=java.util.Random(37)
        repeat(55000){
            val x=random.nextFloat()*3000-1500;val z=random.nextFloat()*12288-6144
            val h=Valley.ground(x.toDouble(),z.toDouble()).toFloat()
            if(h in 3f..440f && abs(Valley.ground(x+4.0,z.toDouble())-h)<3.4)data.put(x).put(h).put(z).put(8+random.nextFloat()*19)
        }
        trees=data.position()/4;upload(8)
        last=0L
    }
    override fun onSurfaceChanged(gl:GL10?,width:Int,height:Int){
        glViewport(0,0,width,height);Matrix.perspectiveM(projection,0,47f,width.toFloat()/height.coerceAtLeast(1),.5f,5900f)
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
        if(time-emitted>.034f && f.state.isEmpty()){
            val a=wake[head];head=(head+1)%wake.size;emitted=time
            for(k in 0..2){a[k]=plane[12+k]-5.85f*plane[k];a[k+3]=plane[12+k]+5.85f*plane[k]}
            a[6]=time
        }
        val strength=((f.speed-39)/30).coerceIn(0.0,1.0)*(1-f.y/1700).coerceIn(0.0,1.0)*(.56+abs(f.bank)*.4)
        trail.clear()
        for(i in 1 until wake.size){
            val a=wake[(head+i-1)%wake.size];val b=wake[(head+i)%wake.size]
            if(a[6]<=0 || time-a[6]>2.6f)continue
            for(k in 0..3 step 3){
                fun p(v:FloatArray,side:Float){
                    val age=time-v[6];val w=side*(.06f+age*.52f)
                    trail.put(v[k]+w*view[0]).put(v[k+1]+w*view[4]-age*.38f).put(v[k+2]+w*view[8])
                        .put((strength*(1-age/2.6)).toFloat()).put(side).put(0f)
                }
                p(a,-1f);p(b,-1f);p(a,1f);p(a,1f);p(b,-1f);p(b,1f)
            }
        }
        counts[7]=trail.position()/6;trail.flip();glBindBuffer(GL_ARRAY_BUFFER,buffers[7]);glBufferData(GL_ARRAY_BUFFER,trail.remaining()*4,trail,GL_STREAM_DRAW)
        Matrix.setIdentityM(model,0);glEnable(GL_BLEND);glBlendFunc(GL_SRC_ALPHA,GL_ONE_MINUS_SRC_ALPHA);glDepthMask(false);draw(7);glDepthMask(true);glDisable(GL_BLEND)
    }
    override fun onDrawFrame(gl:GL10?){
        val now=System.nanoTime();val f=flight;val previous=last;last=now
        val dt=if(previous==0L||f.state.isNotEmpty())0.0 else ((now-previous)*1e-9).coerceIn(0.0,.1)
        if(dt>0){
            average+=(dt-average)*.045
            if(++sample>=90){sample=0;quality=(quality+when{average>.020 -> -.1f;average<.0172 -> .05f;else -> 0f}).coerceIn(.35f,1f)}
        }
        f.advance(dt);time+=dt.toFloat();spin=(spin+dt.toFloat()*(3900+11100*f.power.toFloat()))%360f
        yaw+=(f.heading-yaw)*(1-exp(-7*dt));tilt+=(f.path-tilt)*(1-exp(-5*dt))
        val x=f.x.toFloat();val y=f.y.toFloat();val z=f.z.toFloat()
        val ex=x-17*sin(yaw).toFloat();val ez=z+17*cos(yaw).toFloat()
        val shake=.022f*sin(time*64)*abs(f.power-.6).toFloat()
        val ey=max(y+4.3f-15*sin(tilt).toFloat()+shake,max(0.0,Valley.ground(ex.toDouble(),ez.toDouble())).toFloat()+2)
        Matrix.setLookAtM(view,0,ex,ey,ez,x,y+1.65f,z,0f,1f,0f);Matrix.multiplyMM(vp,0,projection,0,view,0)
        glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT);glUniformMatrix4fv(camera,1,false,vp,0);glUniform3f(eye,ex,ey,ez)
        glUniform1f(clock,time);glUniform1f(detail,quality)
        glUniform3f(velocity,(sin(f.heading)*f.speed).toFloat(),(sin(f.path)*f.speed).toFloat(),(-cos(f.heading)*f.speed).toFloat())
        Matrix.setIdentityM(model,0);Matrix.translateM(model,0,ex,ey,ez);glDepthMask(false);draw(6);glDepthMask(true)
        val i0=floor((ex-6000)/12288+.5).toInt();val i1=floor((ex+6000)/12288+.5).toInt()
        val j0=floor((ez-6000)/12288+.5).toInt();val j1=floor((ez+6000)/12288+.5).toInt()
        for(i in i0..i1)for(j in j0..j1){
            Matrix.setIdentityM(model,0);Matrix.translateM(model,0,i*12288f,0f,j*12288f);draw(0)
            if(abs(ex-i*12288f)<4300 && abs(ez-j*12288f)<9000)draw(5)
        }
        Matrix.setIdentityM(model,0);Matrix.translateM(model,0,x,y,z)
        Matrix.rotateM(model,0,Math.toDegrees(-f.heading).toFloat(),0f,1f,0f)
        Matrix.rotateM(model,0,Math.toDegrees(f.path).toFloat(),1f,0f,0f)
        Matrix.rotateM(model,0,Math.toDegrees(-f.bank).toFloat(),0f,0f,1f);draw(1);model.copyInto(plane)
        Matrix.translateM(model,0,0f,0f,-3.68f);Matrix.rotateM(model,0,spin,0f,0f,1f);draw(2)
        plane.copyInto(model);Matrix.translateM(model,0,0f,0f,.23f);Matrix.rotateM(model,0,(-18*f.roll).toFloat(),1f,0f,0f);draw(3)
        plane.copyInto(model);Matrix.translateM(model,0,0f,0f,3.41f);Matrix.rotateM(model,0,(-20*f.pitch).toFloat(),1f,0f,0f);draw(4)
        vapor(f)
        info=Info((f.speed*3.6).roundToInt(),y.roundToInt().coerceAtLeast(0),f.power.toFloat(),f.state,f.z)
    }
}
