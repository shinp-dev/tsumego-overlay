const path=require("path");
global.window=global;
require(path.resolve(__dirname,"../app/src/main/assets/dcnn.js"));
require(path.resolve(__dirname,"../app/src/main/assets/solver.js"));
const cols="ABCDEFGHJKLMN",size=13,board=Array(size*size).fill(0);
for(const [color,list] of [[1,"F4 G4 H4 J5 K4 L6 L5 F3 M4 F2 M3 N2"],[2,"J4 G3 H3 J3 L4 L3 K2 M2 M1"]])
  for(const loc of list.split(" "))board[(size-Number(loc.slice(1)))*size+cols.indexOf(loc[0])]=color;
const coord=i=>cols[i%size]+(size-Math.floor(i/size));
const r=global.solveTsumego(board,size,1,2500,3);
if(r.error)throw Error(r.error);
console.log(JSON.stringify({...r,moves:r.moves.map(coord),targets:r.targets.map(t=>({...t,index:coord(t.index)})),ranked:r.ranked.map(t=>({...t,index:coord(t.index)}))},null,2));
