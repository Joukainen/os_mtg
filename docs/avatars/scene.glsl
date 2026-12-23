precision highp float; out vec4 paintColor;
uniform vec2 size, off; uniform float seed; uniform int zero;
// ---- noise ----
float h1(vec3 p){ p=fract(p*.3183099+.1); p*=17.; return fract(p.x*p.y*p.z*(p.x+p.y+p.z)); }
float vn(vec3 x){ vec3 i=floor(x),f=fract(x); f=f*f*(3.-2.*f);
 return mix(mix(mix(h1(i),h1(i+vec3(1,0,0)),f.x),mix(h1(i+vec3(0,1,0)),h1(i+vec3(1,1,0)),f.x),f.y),mix(mix(h1(i+vec3(0,0,1)),h1(i+vec3(1,0,1)),f.x),mix(h1(i+vec3(0,1,1)),h1(i+vec3(1,1,1)),f.x),f.y),f.z); }
float fbm(vec3 p){ float a=.5,s=0.; for(int i=zero;i<5;i++){ s+=a*vn(p); p=p*2.03+7.1; a*=.5; } return s; }
float sparks(vec2 u,float n){ float o=0.; for(int k=zero;k<2;k++){ vec2 v=u*(n+4.*float(k))+float(k)*3.7; v.y+=.3*sin(v.x*1.7); vec2 i=floor(v),f=fract(v); float h=h1(vec3(i,2.+float(k))); if(h>.6){ vec2 c=.25+.5*vec2(h1(vec3(i,5.)),h1(vec3(i,9.))); vec2 d=(f-c)*vec2(1.,.55); o+=smoothstep(.05+.05*h,.0,length(d))*(.4+h1(vec3(i,1.))); } } return o; }
// ---- shapes ----
float smin(float a,float b,float k){ float h=max(k-abs(a-b),0.)/k; return min(a,b)-h*h*k*.25; }
float smax(float a,float b,float k){ return -smin(-a,-b,k); }
float ell(vec3 p,vec3 r){ float k0=length(p/r),k1=length(p/(r*r)); return k0*(k0-1.)/k1; }
float cap(vec3 p,vec3 a,vec3 b,float r,float s){ vec3 q=p-a,d=b-a; float t=clamp(dot(q,d)/dot(d,d),0.,1.); return length(q-d*t)-mix(r,s,t); }
float box(vec3 p,vec3 b,float r){ vec3 q=abs(p)-b+r; return length(max(q,0.))+min(max(q.x,max(q.y,q.z)),0.)-r; }
float torus(vec3 p,float R,float r){ return length(vec2(length(p.xy)-R,p.z))-r; }
mat2 rot(float a){ float c=cos(a),s=sin(a); return mat2(c,-s,s,c); }
vec2 U(vec2 a,vec2 b){ return a.x<b.x?a:b; }
// Materials: 1 skin 2 eye 3 hair 4 cloth 5 metal 6 bone 7 glow 8 second cloth 9 teeth 10 dark 11 leaf 12 horn 13 pearl 14 gem
#ifndef JAW
#define JAW 1.
#endif
#ifndef SMILE
#define SMILE 0.
#endif
#ifndef OPEN
#define OPEN 0.
#endif
#ifndef FROWN
#define FROWN .06
#endif
#ifndef AGE
#define AGE .3
#endif
#ifndef LIPS
#define LIPS 1.
#endif
#ifndef TURN
#define TURN .28
#endif
const vec3 EYE=vec3(.265,.06,.575);
float face(vec3 p){
  vec3 q=vec3(abs(p.x),p.yz);
  float d=ell(p-vec3(0,.38,-.12),vec3(.68,.74,.82));
  d=smin(d,ell(p-vec3(0,-.12,.16),vec3(.535,.7,.6)),.22);
  d=smin(d,ell(p-vec3(0,-.75,.42),vec3(.2*JAW,.15,.18)),.3);
  d=smin(d,length(q-vec3(.38*JAW,-.47,.1))-.17,.3);
  d=smin(d,length(q-vec3(.37,-.1,.46))-.15,.18);
  d=smin(d,cap(q,vec3(.08,.2-FROWN,.71),vec3(.44,.27,.5),.075,.06),.12);
  d=smax(d,-ell(q-vec3(.27,.06,.77),vec3(.17,.105,.16)),.12);
  d=smax(d,-ell(q-vec3(.47,-.36,.64),vec3(.1,.2,.12)),.3);
  // Nose
  d=smin(d,cap(p,vec3(0,.16,.7),vec3(0,-.13,.88),.05,.075),.09);
  d=smin(d,length(p-vec3(0,-.17,.9))-.088,.07);
  d=smin(d,length(q-vec3(.1,-.2,.8))-.058,.05);
  d=smax(d,-ell(q-vec3(.052,-.255,.86),vec3(.035,.025,.05)),.03);
  // Folds beside the nose
  d=smax(d,-cap(q,vec3(.16,-.2,.8),vec3(.27+SMILE*.05,-.42,.7),.012,.018),.07);
  // Mouth
  vec3 m=p-vec3(0,-.45,.72); m.y-=SMILE*m.x*m.x*2.2-.02*SMILE;
  float mouth=ell(m,vec3(.2,.02+.1*OPEN,.3));
  d=smin(d,ell(m-vec3(0,.045+.07*OPEN,.0),vec3(.2,.045*LIPS,.1)),.06);
  d=smin(d,ell(m-vec3(0,-.055-.09*OPEN,-.01),vec3(.165,.055*LIPS,.1)),.06);
  d=smax(d,-mouth,.03);
  // Lids
  vec3 e=q-EYE; e.y-=e.x*(.22+FROWN);
  float open=.058*(1.-pow(abs(e.x)/.16,2.));
  float lid=max(length(q-EYE)-.178,-max(abs(e.y+.004)-open,-(e.z)));
  d=smin(d,lid,.035);
  // Ears and neck
  d=smin(d,ell(q-vec3(.7,.02,-.04),vec3(.07,.19,.12)),.05);
  d=smin(d,cap(p,vec3(0,-.5,-.12),vec3(0,-1.6,-.2),.36*mix(.84,1.,JAW),.46),.16);
  return d;
}
float fist(vec3 p){
  float d=box(p,vec3(.3,.25,.2),.12);
  for(int i=zero;i<4;i++){ float x=-.225+.15*float(i); d=smin(d,cap(p,vec3(x,.17,.17),vec3(x,-.08,.23),.092,.085),.035); d=smin(d,cap(p,vec3(x,-.08,.23),vec3(x*.95,-.13,.05),.085,.07),.02); }
  d=smin(d,cap(p,vec3(-.3,-.05,.08),vec3(-.12,-.17,.3),.09,.075),.03); d=smin(d,cap(p,vec3(-.12,-.17,.3),vec3(.07,-.13,.33),.078,.065),.02);
  return smin(d,cap(p,vec3(0,-.15,-.05),vec3(0,-.9,-.35),.2,.26),.1);
}
float palm(vec3 p){
  float d=box(p,vec3(.25,.27,.09),.08);
  d=smin(d,cap(p,vec3(-.2,.2,0),vec3(-.31,.56,.05),.068,.052),.05); d=smin(d,cap(p,vec3(-.07,.24,0),vec3(-.1,.7,.06),.07,.054),.05);
  d=smin(d,cap(p,vec3(.07,.24,0),vec3(.1,.66,.05),.068,.052),.05); d=smin(d,cap(p,vec3(.19,.18,0),vec3(.29,.5,.03),.06,.046),.05);
  d=smin(d,cap(p,vec3(-.18,-.16,.02),vec3(-.42,.05,.1),.09,.07),.08); d=smin(d,cap(p,vec3(-.42,.05,.1),vec3(-.5,.24,.12),.068,.05),.03);
  d=smin(d,ell(p-vec3(-.13,-.12,.08),vec3(.13,.16,.07)),.05);
  return smin(d,cap(p,vec3(0,-.2,-.02),vec3(.08,-1.,-.2),.16,.24),.1);
}
float torso(vec3 p,float w){ p.y-=.24; vec3 q=vec3(abs(p.x),p.yz); float d=cap(q,vec3(.25,-1.62,-.25),vec3(w,-1.95,-.3),.36,.42); return smin(d,ell(p-vec3(0,-2.2,-.05),vec3(w,.8,.55)),.3); }
float strands(vec3 p,float f){ return fbm(vec3(p.x*f,p.y*2.2,p.z*f)); }
vec2 map(vec3 p);
//CHARACTER
vec3 nrm(vec3 p){ vec3 n=vec3(0); for(int i=zero;i<4;i++){ vec3 e=.5773*(2.*vec3(float(((i+3)>>1)&1),float((i>>1)&1),float(i&1))-1.); n+=e*map(p+.0018*e).x; } return normalize(n); }
// Two shadows and the dark of the hollows, in one loop: the graphics driver copies the whole model each time it is mentioned.
vec3 dim(vec3 p,vec3 n,vec3 a,vec3 b){ vec3 o=vec3(1,1,0); float t=.04,s=1.; for(int i=zero;i<49;i++){ int k=i<22?0:i<44?1:2; if(i==22) t=.04; float d=.03+.13*float(i-44); vec3 q=k==0?p+a*t:k==1?p+b*t:p+n*d; float h=map(q).x; if(k==2){ o.z+=(d-h)*s; s*=.75; } else { if(k==0) o.x=min(o.x,7.*h/t); else o.y=min(o.y,7.*h/t); t+=clamp(h,.03,.2); } } return clamp(vec3(o.xy,1.-1.1*o.z),0.,1.); }
vec3 backdrop(vec2 u){
  vec3 q=vec3(u*1.15,seed); float a=fbm(q*1.3+fbm(q*2.1)*1.6),b=fbm(q*2.6+9.+a*2.);
  vec3 cold=mix(vec3(.012,.03,.06),COLD,smoothstep(.3,.85,a)*1.1)+COLD*pow(b,3.)*1.3;
  vec3 hot=mix(vec3(.05,.012,.008),WARM,smoothstep(.36,.8,b)*.9)+WARM*pow(max(b-.35,0.),2.)*6.;
  float side=smoothstep(-.5,1.1,u.x+.5*(a-.5)-.25*u.y);
  vec3 c=mix(cold,hot,side)*mix(1.,.55,smoothstep(.5,1.6,length(u-vec2(0,.1))));
  return c;
}
void main(){
  vec3 col=vec3(0);
  for(int s=zero;s<AA*AA;s++){
    vec2 j=vec2(mod(float(s),float(AA)),floor(float(s)/float(AA)))/float(AA);
    vec2 u=((gl_FragCoord.xy+off+j)/size*2.-1.);
    vec3 ro=vec3(u*1.4+vec2(0,-.24),4.), rd=normalize(vec3(u*.1,-1.));
    float t=0.,m=0.; vec3 p; bool hit=false;
    for(int i=zero;i<110;i++){ p=ro+rd*t; vec2 h=map(p); if(h.x<.0012){ hit=true; m=h.y; break; } t+=h.x*.72; if(t>7.) break; }
    vec3 c=BACK(u);
    if(hit){
      vec3 n=nrm(p); float g=fbm(p*9.),fine=fbm(p*34.);
      if(m<1.5) n=normalize(n+.05*(vec3(fine,fbm(p*34.+5.),fbm(p*34.+9.))-.5)*(1.+AGE*3.));
      vec3 key=normalize(vec3(-.66,.7,.5)),hot=normalize(vec3(.97,.05,-.06)),rim=normalize(vec3(-.8,.4,-.7));
      vec4 mt=material(m,p,n,g,fine); vec3 alb=mt.rgb; float gl=mt.a, spec=m<1.5?.22:m<2.5?1.4:m<3.5?.3:m<4.5?.05:m<5.5?1.5:m<6.5?.25:m>12.5?1.6:.12, sh=m<1.5?18.:m<3.5?40.:m<5.5?38.:m>12.5?60.:22.;
      vec3 dk=dim(p,n,key,hot); float ao=dk.z,sk=dk.x,sw=dk.y; vec3 v=-rd;
      float wrap=m<1.5?.16:.05; float k=max((dot(n,key)+wrap)/(1.+wrap),0.)*mix(.25,1.,sk), w=max((dot(n,hot)+wrap)/(1.+wrap),0.)*mix(.15,1.,sw);
      vec3 lk=KEY*2.7, lw=WARM*3.4, lr=vec3(.45,.68,1.)*1.7;
      vec3 li=lk*k+lw*w+lr*pow(max(dot(n,rim),0.),1.4)*.8+vec3(.05,.065,.1)*(1.+n.y)*ao*1.5+vec3(.13,.1,.09)*ao*max(n.z,0.);
      if(m<1.5) li+=vec3(.5,.1,.04)*(1.-abs(dot(n,key)))*.14*sk*ao;
      c=alb*li*mix(.45,1.,ao);
      c+=spec*(lk*pow(max(dot(n,normalize(key+v)),0.),sh)*sk*.35+lw*pow(max(dot(n,normalize(hot+v)),0.),sh)*sw*.3+lr*pow(max(dot(n,normalize(rim+v)),0.),sh*.6)*.3)*(m>4.5&&m<5.5?alb*2.4+.1:vec3(1));
      if(m>4.5&&m<5.5||m>12.5){ vec3 r=reflect(rd,n); c+=alb*backdrop(r.xy*1.4)*1.5; }
      c+=alb*gl;
      c=mix(c,BACK(u),smoothstep(-1.35,-2.2,p.y)*.55);
    }
    c+=front(u);
    col+=c;
  }
  col/=float(AA*AA);
  col=col*(1.+col*.12)/(1.+col*.75); col=pow(col,vec3(.62,.64,.66)); col=mix(col,col*col*(3.-2.*col),.45);
  paintColor=vec4(col,1.);
}
