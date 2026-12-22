import test, { after } from 'node:test';
import assert from 'node:assert/strict';
import { createRequire } from 'node:module';
import { mkdtemp, mkdir, readFile, rm, writeFile } from 'node:fs/promises';
import { fileURLToPath, pathToFileURL } from 'node:url';
import path from 'node:path';
import ts from 'typescript';
import React, { act } from 'react';
const vueRequire = createRequire(new URL('../../vue-agentstart/package.json', import.meta.url));
const { Window } = await import(pathToFileURL(vueRequire.resolve('happy-dom')));
const window = new Window({url:'https://app.example'});
globalThis.window = window; globalThis.document = window.document; globalThis.IS_REACT_ACT_ENVIRONMENT = true;
const { createRoot } = await import('react-dom/client');
const root = fileURLToPath(new URL('../', import.meta.url));
await mkdir(path.join(root,'node_modules/.tmp'),{recursive:true});
const dir=await mkdtemp(path.join(root,'node_modules/.tmp/object-url-'));
for(const name of ['artifacts','useArtifactUrl']) {
 const source=await readFile(path.join(root,`packages/client/src/${name}.ts`),'utf8');
 const output=ts.transpileModule(source,{compilerOptions:{module:ts.ModuleKind.ESNext,target:ts.ScriptTarget.ES2023}}).outputText.replace(/from '(\.\/[^']+)'/g,"from '$1.mjs'");
 await writeFile(path.join(dir,name+'.mjs'),output);
}
await writeFile(path.join(dir,'host-session-storage.mjs'),'export const getHostAuthHeaders=()=>({});');
const { useArtifactUrl }=await import(pathToFileURL(path.join(dir,'useArtifactUrl.mjs')));
const fetch=globalThis.fetch;
after(async()=>{globalThis.fetch=fetch;await rm(dir,{recursive:true,force:true});await window.happyDOM.abort();});
function Probe({source}) { const media=useArtifactUrl(source);return React.createElement('img',{src:media.url,'data-error':media.error}); }
async function render(source) {
 const node=document.createElement('div');document.body.append(node);const view=createRoot(node);
 await act(async()=>{view.render(React.createElement(Probe,{source}));await new Promise(resolve=>setTimeout(resolve,10));});
 return {node,close:async()=>{await act(async()=>view.unmount());node.remove();}};
}
test('a persisted object URL is authorized by file ownership before a fresh storage URL reaches the image',async()=>{
 const object='https://as-cos.igoodidea.com/artifacts/text2image/2026-12-10/example.png';const signed=object+'?sign=a%2Fb%3D';const id='a'.repeat(64);const requests=[];
 globalThis.fetch=async endpoint=>{requests.push(endpoint);return Response.json({code:'ok',data:endpoint.includes('/resolve?')?{artifactId:id}:{url:signed}});};
 const view=await render(object);
 try {assert.equal(view.node.querySelector('img').getAttribute('src'),signed);assert.equal(requests.length,2);assert.ok(requests[0].includes('/resolve?url='+encodeURIComponent(object)));assert.equal(requests[1],`/chatapi/agent-start/artifacts/${id}/url?download=false`);}
 finally{await view.close();}
});
test('an unrelated full HTTP URL stays unchanged and never receives a gateway prefix',async()=>{
 const object='http://external.example/image.png';globalThis.fetch=async()=>Response.json({code:'ok',data:{}});
 const view=await render(object);try{assert.equal(view.node.querySelector('img').getAttribute('src'),object);}finally{await view.close();}
});

test('legacy application image references load COS bytes directly after authorization',async()=>{
 const id='b'.repeat(64);const signed='https://as-cos.igoodidea.com/artifacts/bb/'+id+'?q-signature=test';const requests=[];
 globalThis.fetch=async endpoint=>{requests.push(endpoint);return Response.json({code:'ok',data:{url:signed}});};
 const view=await render('/agent-start/artifacts/'+id+'/content');
 try {
  const src=view.node.querySelector('img').getAttribute('src');
  assert.equal(src,signed);assert.equal(new URL(src).host,'as-cos.igoodidea.com');
  assert.deepEqual(requests,[`/chatapi/agent-start/artifacts/${id}/url?download=false`]);
  assert.ok(!requests.some(endpoint=>endpoint.includes('/content')));
 } finally {await view.close();}
});
