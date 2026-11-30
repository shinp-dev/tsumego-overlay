const path=require("path");
const assert=require("assert");
global.window=global;
require(path.resolve(process.argv[2]));
require(path.resolve(__dirname,"../app/src/main/assets/solver.js"));
assert.strictEqual(typeof global.evaldcnn,"function","DCNN export missing");
const size=9,b=Array(size*size).fill(0);
b[0]=2;b[1]=1;b[10]=1;
const board=new global.TsumegoBoard(b,size);
assert.strictEqual(board.getBlockInfo(0,0).libs,1);
assert.strictEqual(board.play(9,1).stones[0],0);
for(const turn of [0,1]){
  const out=global.evaldcnn(board,[0,0],turn);
  assert(Array.isArray(out)&&Number.isFinite(out[0])&&out[0]>=0&&out[0]<=1&&out[1]&&out[1].length>=81,"model value/policy interface mismatch");
}
const result=global.solveTsumego(b,size,1,2500,3);
assert(!result.error,result.error);
assert(result.moves.length>0&&result.moves.every(i=>b[i]===0&&board.play(i,1)),"no legal candidates");
console.log("Model smoke test OK:",JSON.stringify(result));
