// Validación de direcciones Monero (red principal) con checksum Keccak-256
const B58='123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz';
const M=(1n<<64n)-1n, rot=(v,n)=>n?((v<<BigInt(n))|(v>>BigInt(64-n)))&M:v;
const RC=['1','8082','800000000000808a','8000000080008000','808b','80000001','8000000080008081','8000000000008009','8a','88','80008009','8000000a','8000808b','800000000000008b','8000000000008089','8000000000008003','8000000000008002','8000000000000080','800a','800000008000000a','8000000080008081','8000000000008080','80000001','8000000080008008'].map(h=>BigInt('0x'+h));
const ROT=[[0,36,3,41,18],[1,44,10,45,2],[62,6,43,15,61],[28,55,25,21,56],[27,20,39,8,14]];
function keccak(data){
  const pad=new Uint8Array((Math.floor(data.length/136)+1)*136);pad.set(data);pad[data.length]|=1;pad[pad.length-1]|=128;
  const A=[...Array(5)].map(()=>Array(5).fill(0n));
  for(let o=0;o<pad.length;o+=136){
    for(let i=0;i<17;i++){let v=0n;for(let j=7;j>=0;j--)v=(v<<8n)|BigInt(pad[o+i*8+j]);A[i%5][i/5|0]^=v}
    for(const rc of RC){
      const C=A.map(c=>c[0]^c[1]^c[2]^c[3]^c[4]),D=C.map((_,x)=>C[(x+4)%5]^rot(C[(x+1)%5],1)),B=[...Array(5)].map(()=>Array(5));
      for(let x=0;x<5;x++)for(let y=0;y<5;y++)B[y][(2*x+3*y)%5]=rot(A[x][y]^D[x],ROT[x][y]);
      for(let x=0;x<5;x++)for(let y=0;y<5;y++)A[x][y]=B[x][y]^((B[(x+1)%5][y]^M)&B[(x+2)%5][y]);
      A[0][0]^=rc;
    }
  }
  const out=[];for(let i=0;i<4;i++){let v=A[i][0];for(let j=0;j<8;j++){out.push(Number(v&255n));v>>=8n}}return out;
}
function validXmr(a){
  if(a.length!==95&&a.length!==106)return false;
  const sizes={2:1,3:2,5:3,6:4,7:5,9:6,10:7,11:8},out=[];
  for(let i=0;i<a.length;i+=11){
    const block=a.slice(i,i+11);let n=0n;
    for(const c of block){const k=B58.indexOf(c);if(k<0)return false;n=n*58n+BigInt(k)}
    const size=sizes[block.length];if(!size||n>>BigInt(size*8))return false;
    for(let j=size-1;j>=0;j--)out.push(Number((n>>BigInt(j*8))&255n));
  }
  const sum=keccak(Uint8Array.from(out.slice(0,-4)));
  if(!out.slice(-4).every((b,i)=>b===sum[i]))return false;
  return a.length===95?(out[0]===18||out[0]===42):out[0]===19;
}
if(typeof module!=='undefined')module.exports=validXmr;
