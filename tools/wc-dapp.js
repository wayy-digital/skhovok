// Plays the site, using the official client. Talks to the test through files in DIR.
const fs=require('fs'),M=require('module');const {HttpsProxyAgent}=require('https-proxy-agent');const {ethers}=require('ethers');
if(process.env.HTTPS_PROXY){const RealWS=require('ws');const agent=new HttpsProxyAgent(process.env.HTTPS_PROXY,{ca:fs.readFileSync(process.env.NODE_EXTRA_CA_CERTS||'/root/.ccr/ca-bundle.crt')});
class W extends RealWS{constructor(u,p,o){super(u,p,{...(o||{}),agent})}};const o=M._load;M._load=function(r,...a){return r==='ws'?W:o.call(this,r,...a)};}
const {SignClient}=require('@walletconnect/sign-client');const DIR=process.argv[2];const out=(k,v)=>{fs.writeFileSync(DIR+'/'+k+'.tmp',typeof v==='string'?v:JSON.stringify(v));fs.renameSync(DIR+'/'+k+'.tmp',DIR+'/'+k)};
const wait=async f=>{while(!fs.existsSync(DIR+'/'+f))await new Promise(r=>setTimeout(r,100))};
(async()=>{const c=await SignClient.init({projectId:process.argv[3],metadata:{name:'Тестовий сайт',description:'t',url:'https://site.example',icons:['https://site.example/i.png']},logger:'silent',storageOptions:{database:':memory:'}});
const ev=[];c.on('session_event',e=>ev.push(e.params.event));c.on('session_delete',()=>out('deleted','1'));c.on('session_extend',()=>out('extended','1'));
const ns={eip155:{chains:['eip155:1','eip155:137','eip155:999999'],methods:['eth_sendTransaction','personal_sign','eth_signTypedData_v4'],events:['chainChanged','accountsChanged']},solana:{chains:['solana:5eykt4UsFv8P8NJdTREpY1vzqKqZKvdp'],methods:['solana_signMessage'],events:[]}};
const r0=await c.connect({optionalNamespaces:ns});out('uri0',r0.uri);out('rejected',await r0.approval().then(()=>'approved',e=>String(e.code)+' '+e.message));
const rb=await c.connect({requiredNamespaces:{eip155:{chains:['eip155:999999'],methods:['personal_sign'],events:[]}}});out('urib',rb.uri);out('unsupported',await rb.approval().then(()=>'approved',e=>String(e.code)+' '+e.message));
const r=await c.connect({requiredNamespaces:{eip155:{chains:['eip155:1'],methods:['eth_sendTransaction','personal_sign','eth_signTransaction'],events:['chainChanged','accountsChanged']}},optionalNamespaces:ns});out('uri1',r.uri);const s=await r.approval();
const me=s.namespaces.eip155.accounts[0].split(':')[2];out('session',{accounts:s.namespaces.eip155.accounts,peer:s.peer.metadata.name,keys:Object.keys(s.namespaces),ack:s.acknowledged});
const rq=(method,params,chain='eip155:1')=>c.request({topic:s.topic,chainId:chain,request:{method,params}}).then(x=>x,e=>'ERR '+e.code+' '+e.message);
const msg='Вхід на сайт';const sig=await rq('personal_sign',[ethers.hexlify(ethers.toUtf8Bytes(msg)),me]);out('sign',ethers.verifyMessage(msg,sig)===me?'ok':sig);
const td={types:{EIP712Domain:[{name:'name',type:'string'},{name:'chainId',type:'uint256'}],Order:[{name:'to',type:'address'},{name:'amount',type:'uint256'}]},primaryType:'Order',domain:{name:'Shop',chainId:1},message:{to:me,amount:'5'}};const {EIP712Domain,...t}=td.types;
const ts=await rq('eth_signTypedData_v4',[me,JSON.stringify(td)]);out('typed',ethers.verifyTypedData(td.domain,t,td.message,ts)===me?'ok':ts);
out('refused',await rq('personal_sign',['0x6869',me]));
out('unsafe',await c.request({topic:s.topic,chainId:'eip155:1',request:{method:'eth_signTransaction',params:[{}]}}).then(String,e=>e.code+' '+e.message));
out('tx',await rq('eth_sendTransaction',[{from:me,to:'0x1111111111111111111111111111111111111234',value:'0x16345785d8a0000',data:'0x'}]));
await c.ping({topic:s.topic}).then(()=>out('ping','ok'),e=>out('ping',String(e)));
await wait('restarted');const s2=await rq('personal_sign',[ethers.hexlify(ethers.toUtf8Bytes('after restart')),me]);out('again',ethers.verifyMessage('after restart',s2)===me?'ok':s2);
await wait('second');const r2=await c.connect({optionalNamespaces:{eip155:ns.eip155}});out('uri2',r2.uri);const q=await r2.approval();await c.disconnect({topic:q.topic,reason:{code:6000,message:'bye'}});out('bye','1');
setTimeout(()=>process.exit(0),15000)})().catch(e=>{out('fatal',String(e.stack));process.exit(1)});
