/* Original adapter for dcnn-eval 3.0.1; no external code or weights in this repository. */
(function(root){
"use strict";
const other=c=>3-c;
class Board {
  constructor(stones,size){
    this.size=size;this.stones=Array.from(stones);this.ids=new Int16Array(stones.length);
    this.groups=[];this.adj=Array.from({length:stones.length},(_,i)=>{
      const x=i%size,y=(i/size)|0;
      return [x?i-1:-1,x+1<size?i+1:-1,y?i-size:-1,y+1<size?i+size:-1].filter(j=>j>=0);
    });
    for(let i=0;i<stones.length;i++){
      if(!this.stones[i]||this.ids[i])continue;
      const c=this.stones[i],id=(this.groups.length+1)*(c===1?1:-1);
      const cells=[i],libs=new Set();this.ids[i]=id;
      for(let j=0;j<cells.length;j++)for(const k of this.adj[cells[j]]){
        if(!this.stones[k])libs.add(k);
        else if(this.stones[k]===c&&!this.ids[k]){this.ids[k]=id;cells.push(k);}
      }
      this.groups.push({id,color:c,cells,libs});
    }
    this.byId=new Map(this.groups.map(g=>[g.id,g]));
  }
  inBounds(x,y){return x>=0&&x<this.size&&y>=0&&y<this.size;}
  get(x,y){return this.inBounds(x,y)?this.ids[y*this.size+x]:0;}
  getBlockInfo(x,y){
    const g=this.byId.get(this.get(x,y));
    return g?{libs:g.libs.size,size:g.cells.length}:{libs:0,size:0};
  }
  play(i,c){
    if(i<0||i>=this.stones.length||this.stones[i])return null;
    const cells=this.stones.slice();cells[i]=c;
    for(const g of this.groups)if(g.color!==c&&g.libs.size===1&&g.libs.has(i))
      for(const j of g.cells)cells[j]=0;
    const next=new Board(cells,this.size);
    const group=next.byId.get(next.ids[i]);
    return group&&group.libs.size?next:null;
  }
}
function representative(g,size){
  let x=0,y=0;for(const i of g.cells){x+=i%size;y+=(i/size)|0;}
  x/=g.cells.length;y/=g.cells.length;
  return g.cells.reduce((best,i)=>
    Math.abs(i%size-x)+Math.abs(((i/size)|0)-y)<Math.abs(best%size-x)+Math.abs(((best/size)|0)-y)?i:best,g.cells[0]);
}
function targetPriority(board,g){
  // Prefer contested groups with few liberties. Avoid treating remote living
  // walls as a target merely because they contain many stones.
  let contact=0;
  for(const lib of g.libs)for(const j of board.adj[lib])if(board.stones[j]===other(g.color))contact++;
  return (1+Math.min(contact,6)*.45)/(1+g.libs.size*.38);
}
function predict(board,g,turn){
  const i=representative(g,board.size);
  const output=root.evaldcnn(board,[i%board.size,(i/board.size)|0],g.color===turn?1:0);
  if(!Array.isArray(output)||!Number.isFinite(output[0])||output[0]<0||output[0]>1||
     !output[1]||!Number.isInteger(Math.sqrt(output[1].length))||output[1].length<81)
    throw Error("dcnn-eval value/policy API mismatch");
  return {value:output[0],policy:Array.from(output[1]),anchor:i};
}
function policyAt(pred,move,size){
  const w=Math.sqrt(pred.policy.length),h=(w/2)|0;
  const x=move%size-pred.anchor%size+h;
  const y=((move/size)|0)-((pred.anchor/size)|0)+h;
  if(x<0||x>=w||y<0||y>=w)return 0;
  const p=pred.policy[y*w+x];return Number.isFinite(p)&&p>0?p:0;
}
function solve(stones,size,turn,budget,count){
  const start=Date.now(),deadline=start+Math.max(100,Math.min(5000,budget));
  let evaluations=0;
  try{
    if(![9,13].includes(size)||stones.length!==size*size||![1,2].includes(turn)||
       stones.some(c=>![0,1,2].includes(c)))throw Error("盤面が不正です");
    if(typeof root.evaldcnn!=="function")throw Error("同梱モデルを読み込めません");
    const board=new Board(stones,size);
    if(!board.groups.length)return {moves:[],evaluations,millis:Date.now()-start};
    if(board.groups.some(g=>!g.libs.size))throw Error("呼吸点がない石を認識しました。盤面枠を確認してください");
    const targets=board.groups.map(g=>({g,weight:targetPriority(board,g)})).sort((a,b)=>b.weight-a.weight);
    // At most two groups per color; no user selection required.
    const picked=[];
    for(const color of [turn,other(turn)])picked.push(...targets.filter(t=>t.g.color===color).slice(0,2));
    picked.sort((a,b)=>b.weight-a.weight);
    const active=[];
    for(const t of picked){
      if(active.length&&Date.now()>=deadline)break;
      const pred=predict(board,t.g,turn);evaluations++;
      active.push({...t,pred});
    }
    const occupied=stones.map((c,i)=>c?i:-1).filter(i=>i>=0);
    const x=occupied.map(i=>i%size),y=occupied.map(i=>(i/size)|0);
    const left=Math.max(0,Math.min(...x)-2),right=Math.min(size-1,Math.max(...x)+2);
    const top=Math.max(0,Math.min(...y)-2),bottom=Math.min(size-1,Math.max(...y)+2);
    const candidates=[];
    for(let yy=top;yy<=bottom;yy++)for(let xx=left;xx<=right;xx++){
      const i=yy*size+xx;if(stones[i])continue;
      // Reject distant empty moves before any NN evaluation.
      let proximity=false;
      for(let dy=-2;dy<=2&&!proximity;dy++)for(let dx=-2;dx<=2;dx++)
        if(Math.abs(dx)+Math.abs(dy)<=2&&board.inBounds(xx+dx,yy+dy)&&stones[(yy+dy)*size+xx+dx]){proximity=true;break;}
      if(!proximity)continue;
      let prior=0,tactic=0;
      for(const t of active){
        prior+=t.weight*policyAt(t.pred,i,size);
        if(t.g.libs.has(i)){
          if(t.g.libs.size===1)tactic+=.6*t.weight;
          else if(t.g.libs.size===2)tactic+=.1*t.weight;
        }
      }
      if(prior<=0&&tactic<=0)continue;
      const next=board.play(i,turn);if(!next)continue;
      candidates.push({i,next,prior:prior+tactic,score:0});
    }
    candidates.sort((a,b)=>b.prior-a.prior||a.i-b.i);
    if(!candidates.length)return {moves:[],evaluations,millis:Date.now()-start};
    const topMoves=candidates.slice(0,Math.min(8,Math.max(3,count*2+2)));
    // Evaluate only a bounded shortlist of legal moves, not every empty point.
    // Compare remaining original groups on the opponent's turn.
    const refined=[];
    for(const c of topMoves){
      if(Date.now()>=deadline)break;
      let sum=0,weight=0,complete=true;
      for(const t of active){
        if(Date.now()>=deadline){complete=false;break;}
        const survivor=t.g.cells.find(i=>c.next.stones[i]===t.g.color);
        let safety=0;
        if(survivor!==undefined){
          safety=predict(c.next,c.next.byId.get(c.next.ids[survivor]),other(turn)).value;
          evaluations++;
        }
        sum+=t.weight*(t.g.color===turn?safety:1-safety);weight+=t.weight;
      }
      if(complete&&weight)c.score=sum/weight+.06*c.prior,refined.push(c);
    }
    refined.sort((a,b)=>b.score-a.score||b.prior-a.prior);
    const chosen=[...refined,...candidates.filter(c=>!refined.includes(c))].slice(0,Math.max(1,Math.min(3,count)));
    return {moves:chosen.map(c=>c.i),evaluations,millis:Date.now()-start};
  }catch(e){return {error:String(e.message||e),evaluations,millis:Date.now()-start};}
}
root.solveTsumego=solve;
root.TsumegoBoard=Board;
})(typeof window!=="undefined"?window:globalThis);
