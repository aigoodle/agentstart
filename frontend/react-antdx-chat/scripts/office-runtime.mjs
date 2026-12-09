import { mkdtemp, mkdir, readFile, writeFile, rm } from 'node:fs/promises';
import { fileURLToPath, pathToFileURL } from 'node:url';
import path from 'node:path';
import ts from 'typescript';
/** Load the real JSON catalog and locally bundled HTML without a browser test dependency. */
export async function loadOfficeModels(names) {
 const root=fileURLToPath(new URL('../modules/office/',import.meta.url));const tempRoot=path.join(root,'node_modules/.tmp');await mkdir(tempRoot,{recursive:true});const dir=await mkdtemp(path.join(tempRoot,'runtime-'));
 try{
  for(const name of ['catalog','workflow','export','html-templates','template-engine','dialog-layout']){
   let source=await readFile(path.join(root,`src/${name}.ts`),'utf8');
   const imports=[...source.matchAll(/import (\w+) from '([^']+\.(?:json|html)\??(?:raw)?)';/g)];
   for(const [statement,binding,relative] of imports){const text=await readFile(path.join(root,'src',relative.replace('?raw','')),'utf8');source=source.replace(statement,`const ${binding} = ${relative.endsWith('.json')?text:JSON.stringify(text)};`);}
   const output=ts.transpileModule(source,{compilerOptions:{module:ts.ModuleKind.ESNext,target:ts.ScriptTarget.ES2023}}).outputText.replace(/(['"])\.\/(catalog|html-templates)(['"])/g,'$1./$2.mjs$3');
   await writeFile(path.join(dir,`${name}.mjs`),output);
  }
  return await Promise.all(names.map(name=>import(pathToFileURL(path.join(dir,`${name}.mjs`)))));
 }finally{await rm(dir,{recursive:true,force:true});}
}
