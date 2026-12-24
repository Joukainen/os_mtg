const log=t=>{document.getElementById('log').textContent+=t+'\n';};
const VS="#version 300 es\nin vec2 a;void main(){gl_Position=vec4(a,0.,1.);}";
const wait=()=>new Promise(r=>{ const c=new MessageChannel(); c.port1.onmessage=()=>r(); c.port2.postMessage(0); });
const pause=ms=>new Promise(r=>setTimeout(r,ms));
function begin(gl,fs){ const p=gl.createProgram(); p.parts=[]; for(const [t,s] of [[gl.VERTEX_SHADER,VS],[gl.FRAGMENT_SHADER,'#version 300 es\n'+fs]]){ const h=gl.createShader(t); gl.shaderSource(h,s); gl.compileShader(h); gl.attachShader(p,h); p.parts.push(h); } gl.linkProgram(p); return p; }
async function ready(gl,p){ const x=gl.getExtension('KHR_parallel_shader_compile'); while(x&&!gl.getProgramParameter(p,x.COMPLETION_STATUS_KHR)) await pause(200); for(const h of p.parts) if(!gl.getShaderParameter(h,gl.COMPILE_STATUS)) throw Error(gl.getShaderInfoLog(h).slice(0,900)); if(!gl.getProgramParameter(p,gl.LINK_STATUS)) throw Error('link '+gl.getProgramInfoLog(p)); return p; }
// Oil paint: each point takes the calmest of eight directions around it, stretched along the shape; then bristles and canvas.
const OIL=`precision highp float; out vec4 paintColor; uniform sampler2D t; uniform vec2 size;
vec3 T(vec2 p){ return texture(t,p/size).rgb; } float L(vec2 p){ return dot(T(p),vec3(.3,.6,.1)); }
float h(vec2 p){ return fract(sin(dot(p,vec2(12.9898,78.233)))*43758.5453); } float n(vec2 x){ vec2 i=floor(x),f=fract(x); f=f*f*(3.-2.*f); return mix(mix(h(i),h(i+vec2(1,0)),f.x),mix(h(i+vec2(0,1)),h(i+vec2(1,1)),f.x),f.y); }
void main(){ vec2 p=gl_FragCoord.xy; float s=size.x/512.; vec3 J=vec3(0);
 for(int y=-2;y<=2;y++) for(int x=-2;x<=2;x++){ vec2 q=p+vec2(x,y)*2.5*s,e=vec2(1.5*s,0); vec2 g=vec2(L(q+e)-L(q-e),L(q+e.yx)-L(q-e.yx)); J+=vec3(g.x*g.x,g.y*g.y,g.x*g.y); }
 float a=.5*atan(2.*J.z,J.x-J.y)+1.5708; float strong=clamp(sqrt((J.x-J.y)*(J.x-J.y)+4.*J.z*J.z)/(J.x+J.y+1e-4),0.,1.); if(J.x+J.y<.0015) a=mix(n(p/s/38.)*4.,a,clamp((J.x+J.y)/.0015,0.,1.));
 vec2 d=vec2(cos(a),sin(a)),o=vec2(-d.y,d.x); float detail=clamp((J.x+J.y)*14.,0.,1.), R=mix(10.,3.6,detail)*s; vec4 sum=vec4(0);
 for(int k=0;k<8;k++){ float b=float(k)*.7854; vec3 m=vec3(0),v=vec3(0); float w=0.; for(int i=0;i<4;i++) for(int j=-1;j<=1;j++){ float r=(float(i)+.4)/3.6*R, c=b+float(j)*.27; vec2 q=d*cos(c)*r*(1.+.9*strong)+o*sin(c)*r*(1.-.35*strong); vec3 z=T(p+q); m+=z; v+=z*z; w+=1.; } m/=w; v=abs(v/w-m*m); float q=1./(1.+pow(900.*(v.r+v.g+v.b),4.)); q=max(q,1e-6); sum+=vec4(m*q,q); }
 vec3 c=sum.rgb/sum.a; vec2 q=vec2(dot(p,d),dot(p,o))/s; float br=n(vec2(q.x*.05,q.y*.9))*.6+n(vec2(q.x*.11,q.y*1.9)+7.)*.4;
 c*=1.+(br-.5)*.34; c=mix(vec3(dot(c,vec3(.3,.6,.1))),c,1.12); float weave=sin(p.x/s*2.1)*sin(p.y/s*2.1); c*=1.+weave*.018+(h(p)-.5)*.02; vec2 u=p/size*2.-1.; c*=1.-.32*pow(length(u)*.78,3.); paintColor=vec4(c,1.); }`;
window.paint=async(name,N=512,AA=2,save=false)=>{
  const ch=CHARS[name], src=await (await fetch('scene.glsl')).text(); const c=document.createElement('canvas'); c.width=c.height=N; const gl=c.getContext('webgl2',{preserveDrawingBuffer:true,antialias:false}); if(!gl) throw Error('no webgl');
  const defs=Object.entries({...ch.def,AA}).map(([k,v])=>`#define ${k} ${v}`).join('\n'); const [top,...rest]=src.split('//CHARACTER');
  const at=top.indexOf('// ---- noise'); const back='vec3 backdrop(vec2 u);\n';
  const t0=performance.now(), ps=begin(gl,top.slice(0,at)+defs+'\n'+back+top.slice(at)+ch.code+rest.join('')), os=begin(gl,OIL), p=await ready(gl,ps), o=await ready(gl,os), t1=performance.now();
  const b=gl.createBuffer(); gl.bindBuffer(gl.ARRAY_BUFFER,b); gl.bufferData(gl.ARRAY_BUFFER,new Float32Array([-1,-1,3,-1,-1,3]),gl.STATIC_DRAW);
  const tex=gl.createTexture(); gl.bindTexture(gl.TEXTURE_2D,tex); gl.texImage2D(gl.TEXTURE_2D,0,gl.RGBA,N,N,0,gl.RGBA,gl.UNSIGNED_BYTE,null); for(const [k,v] of [[gl.TEXTURE_MIN_FILTER,gl.LINEAR],[gl.TEXTURE_MAG_FILTER,gl.LINEAR],[gl.TEXTURE_WRAP_S,gl.CLAMP_TO_EDGE],[gl.TEXTURE_WRAP_T,gl.CLAMP_TO_EDGE]]) gl.texParameteri(gl.TEXTURE_2D,k,v);
  const fb=gl.createFramebuffer(); gl.bindFramebuffer(gl.FRAMEBUFFER,fb); gl.framebufferTexture2D(gl.FRAMEBUFFER,gl.COLOR_ATTACHMENT0,gl.TEXTURE_2D,tex,0); gl.viewport(0,0,N,N);
  const use=(q)=>{ gl.useProgram(q); const a=gl.getAttribLocation(q,'a'); gl.enableVertexAttribArray(a); gl.vertexAttribPointer(a,2,gl.FLOAT,false,0,0); gl.uniform2f(gl.getUniformLocation(q,'size'),N,N); };
  use(p); gl.uniform1f(gl.getUniformLocation(p,'seed'),ch.seed); gl.uniform2f(gl.getUniformLocation(p,'off'),0,0); gl.enable(gl.SCISSOR_TEST); const one=new Uint8Array(4);
  // Small pieces, so that the graphics card is never blocked for long.
  for(let y=0;y<N;y+=64) for(let x=0;x<N;x+=64){ gl.scissor(x,y,64,64); gl.drawArrays(gl.TRIANGLES,0,3); gl.readPixels(x,y,1,1,gl.RGBA,gl.UNSIGNED_BYTE,one); if(x===0) await wait(); }
  gl.disable(gl.SCISSOR_TEST); gl.bindFramebuffer(gl.FRAMEBUFFER,null); use(o); gl.drawArrays(gl.TRIANGLES,0,3); gl.finish();
  const old=document.getElementById(name); c.id=name; c.style.width=(window.shown||340)+'px'; old?old.replaceWith(c):document.getElementById('o').append(c);
  if(save){ const small=document.createElement('canvas'); small.width=small.height=256; const x=small.getContext('2d'); x.imageSmoothingQuality='high'; x.drawImage(c,0,0,256,256); const web=await new Promise(r=>small.toBlob(r,'image/webp',.88)); await fetch('/save/'+name+'.webp',{method:'POST',body:web}); const blob=await new Promise(r=>c.toBlob(r,'image/png')); await fetch('/save/'+name+'.png',{method:'POST',body:blob}); }
  gl.getExtension('WEBGL_lose_context'); return name+' compiled in '+Math.round(t1-t0)+' ms, painted in '+Math.round(performance.now()-t1)+' ms';
};
