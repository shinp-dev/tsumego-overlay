"""Convert the pinned CGI FTL Caffe2 prediction graph to ONNX.
Reference conversion only: does not implement C51 features or RZS search.
Requires numpy and onnx. Reject unknown operators/fillers rather than approximating.
"""
import argparse
import struct
from pathlib import Path
import numpy as np
import onnx
from onnx import helper, numpy_helper, TensorProto

def fields(raw):
    i = 0
    def varint():
        nonlocal i
        out = shift = 0
        while True:
            if i >= len(raw) or shift > 70:
                raise ValueError("Invalid protobuf varint")
            b = raw[i]; i += 1
            out |= (b & 127) << shift
            if not b & 128:
                return out
            shift += 7
    result = {}
    while i < len(raw):
        tag = varint(); n, t = tag >> 3, tag & 7
        if t == 0:
            value = varint()
        elif t in (1, 5):
            length = 8 if t == 1 else 4
            value = raw[i:i+length]; i += length
            if len(value) != length:
                raise ValueError("Truncated fixed field")
        elif t == 2:
            length = varint()
            value = raw[i:i+length]; i += length
            if len(value) != length:
                raise ValueError("Truncated byte field")
        else:
            raise ValueError(f"Unsupported protobuf wire type {t}")
        result.setdefault(n, []).append((t, value))
    return result

def vals(f, n):
    return [v for _,v in f.get(n, [])]

def first(f, n, default=None):
    v = vals(f,n)
    return v[0] if v else default

def text(f,n):
    return first(f,n,b"").decode("utf-8")

def ints(f,n):
    result=[]
    for t,v in f.get(n,[]):
        if t==0:
            result.append(v)
        elif t==2:
            x=shift=0
            for b in v:
                x |= (b&127)<<shift
                if b&128: shift+=7
                else: result.append(x); x=shift=0
            if shift: raise ValueError("Truncated packed int")
        else: raise ValueError("Expected integer")
    return result

def floats(f,n):
    out=[]
    for t,v in f.get(n,[]):
        if t not in (2,5) or len(v)%4: raise ValueError("Expected floats")
        out.extend(np.frombuffer(v,dtype="<f4"))
    return out

def ops(file):
    for raw in vals(fields(file.read_bytes()),2):
        f=fields(raw)
        args={}
        for a in vals(f,5):
            arg=fields(a)
            args[text(arg,1)]=arg
        yield text(f,4),[x.decode() for x in vals(f,1)],[x.decode() for x in vals(f,2)],args

def intarg(args,key,default):
    return first(args.get(key,{}),3,default)

def floatarg(args,key,default):
    v=floats(args.get(key,{}),2)
    return float(v[0]) if v else default

def read_weights(file):
    w={}
    for typ,inputs,outputs,args in ops(file):
        if inputs or len(outputs)!=1 or typ not in ("GivenTensorFill","GivenTensorIntFill","GivenTensorInt64Fill"):
            raise ValueError(f"Unsupported initializer: {typ} {outputs}")
        shape=ints(args.get("shape",{}),6)
        if typ=="GivenTensorFill":
            data=np.array(floats(args.get("values",{}),5),dtype=np.float32)
        else:
            data=np.array(ints(args.get("values",{}),6),dtype=np.int64 if typ.endswith("64Fill") else np.int32)
        if data.size != int(np.prod(shape,dtype=np.int64)):
            raise ValueError(f"Initializer size mismatch: {outputs[0]}")
        w[outputs[0]]=data.reshape(shape)
    return w

def convert(graph,weights,out):
    w=read_weights(weights)
    nodes=[]
    names={"data":"data"}
    initialized={}
    def init(name,array):
        if name not in initialized:
            initialized[name]=numpy_helper.from_array(np.asarray(array),name)
        return name
    def resolve(name):
        if name in names: return names[name]
        if name not in w: raise ValueError(f"Unknown input {name}")
        return init(name,w[name])
    for idx,(typ,src,dst,args) in enumerate(ops(graph)):
        if len(dst)!=1: raise ValueError(f"Unexpected outputs: {typ} {dst}")
        inputs=[resolve(n) for n in src]
        output=f"{dst[0]}__{idx}"
        kw={}
        op=typ
        if typ=="Conv":
            if intarg(args,"group",1)!=1: raise ValueError("Unexpected grouped convolution")
            stride=intarg(args,"stride",1);pad=intarg(args,"pad",0)
            kw={"strides":[stride,stride],"pads":[pad]*4}
        elif typ=="SpatialBN":
            if intarg(args,"is_test",0)!=1: raise ValueError("Training BN unsupported")
            op="BatchNormalization";kw={"epsilon":floatarg(args,"epsilon",1e-5)}
        elif typ in ("Mul","Add") and intarg(args,"broadcast",0):
            if intarg(args,"axis",1)!=1 or src[1] not in w or w[src[1]].ndim!=1:
                raise ValueError(f"Unexpected Caffe2 broadcast: {src}")
            inputs[1]=init(src[1]+"__nchw",w[src[1]].reshape(1,-1,1,1))
        elif typ=="FC":
            flat=output+"__flat"
            nodes.append(helper.make_node("Flatten",[inputs[0]],[flat],axis=1))
            inputs[0]=flat
            op="Gemm";kw={"transB":1}
        elif typ=="Flatten":
            kw={"axis":intarg(args,"axis",1)}
        elif typ=="Softmax":
            kw={"axis":intarg(args,"axis",1)}
        elif typ not in ("Add","Mul","Sum","Relu","Tanh"):
            raise ValueError(f"Unsupported operator {typ}")
        nodes.append(helper.make_node(op,inputs,[output],**kw))
        names[dst[0]]=output
    for n in ("softmax","tanh"):
        if n not in names: raise ValueError(f"Missing FTL output {n}")
        nodes.append(helper.make_node("Identity",[names[n]],[n]))
    model=helper.make_model(helper.make_graph(
        nodes,"CGI-FTL-19",
        [helper.make_tensor_value_info("data",TensorProto.FLOAT,[1,51,19,19])],
        [helper.make_tensor_value_info("softmax",TensorProto.FLOAT,[1,None]),
         helper.make_tensor_value_info("tanh",TensorProto.FLOAT,[1,None])],
        list(initialized.values())),
        opset_imports=[helper.make_opsetid("",13)],producer_name="shinp-studio-reference-converter")
    model.ir_version=8
    model=onnx.shape_inference.infer_shapes(model,strict_mode=True)
    onnx.checker.check_model(model,full_check=True)
    onnx.save(model,str(out))
    print(f"Converted {len(nodes)} operators; saved {out}. Reference parity and C51 features still required.")

if __name__=="__main__":
    p=argparse.ArgumentParser()
    p.add_argument("graph",type=Path)
    p.add_argument("weights",type=Path)
    p.add_argument("output",type=Path)
    a=p.parse_args()
    convert(a.graph,a.weights,a.output)
