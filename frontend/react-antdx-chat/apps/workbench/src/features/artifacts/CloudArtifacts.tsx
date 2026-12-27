import { useEffect, useState } from 'react';
import { Alert, Button, Collapse, Empty, Input, Modal, Space, Tag } from 'antd';
import { DownloadOutlined, FileOutlined, ReloadOutlined } from '@ant-design/icons';
import { artifactUrl, getArtifact, listArtifacts, retryArtifact, type StoredArtifact } from '@agentstart/client/artifacts';
import './artifacts.css';
const names: Record<string, string> = { image: '图片', video: '视频 / 短剧', audio: '音频', pdf: 'PDF', html: 'HTML', document: '文档', spreadsheet: '表格', file: '其他文件' };
const states = { READY: '已归档', PENDING: '等待转存', TRANSFERRING: '转存中', FAILED: '转存失败' };
export default function CloudArtifacts() {
 const [files, setFiles] = useState<StoredArtifact[]>([]);
 const [query, setQuery] = useState('');
 const [error, setError] = useState('');
 const [busy, setBusy] = useState(false);
 const [more, setMore] = useState(false);
 const [preview, setPreview] = useState<{ file: StoredArtifact; url: string }>();
 const [opening, setOpening] = useState<string>();
 async function load(append = false) {
  setBusy(true); setError('');
  try { const rows = await listArtifacts(append ? files.length : 0); setFiles(old => append ? [...new Map([...old, ...rows].map(file => [file.id, file])).values()] : rows); setMore(rows.length === 100); }
  catch (e) { setError(e instanceof Error ? e.message : '加载失败'); }
  finally { setBusy(false); }
 }
 useEffect(() => { let active = true; listArtifacts().then(rows => { if (active) { setFiles(rows); setMore(rows.length === 100); } }).catch(e => { if (active) setError(e instanceof Error ? e.message : '加载失败'); }); return () => { active = false; }; }, []);
 const pendingIds = files.filter(file => file.status === 'PENDING' || file.status === 'TRANSFERRING').map(file => file.id).join(',');
 useEffect(() => {
  if (!pendingIds) return;
  let active = true;
  const timer = setInterval(() => {
   if (document.hidden) return;
   void Promise.all(pendingIds.split(',').map(id => getArtifact(id))).then(rows => { if (active) setFiles(old => [...new Map([...old, ...rows].map(file => [file.id, file])).values()]); }).catch(() => {});
  }, 5000);
  return () => { active = false; clearInterval(timer); };
 }, [pendingIds]);
 async function open(file: StoredArtifact, download = false) {
  setOpening(file.id); setError('');
  try {
   const { url } = await artifactUrl(file.id, download);
   if (download || !['image', 'video', 'audio', 'pdf'].includes(file.kind)) {
    const link = document.createElement('a'); link.href = url; link.rel = 'noopener noreferrer'; link.target = '_blank'; link.click();
   } else setPreview({ file, url });
  } catch (e) { setError(e instanceof Error ? e.message : '打开失败'); }
  finally { setOpening(undefined); }
 }
 const groups = new Map<string, StoredArtifact[]>();
 for (const file of files.filter(f => `${f.title} ${f.filename} ${f.conversationId} ${f.source}`.toLowerCase().includes(query.trim().toLowerCase()))) {
  groups.set(file.conversationId, [...(groups.get(file.conversationId) || []), file]);
 }
 return <section className="artifact-archive" aria-label="会话成果归档">
  <div className="artifact-archive-toolbar"><Input aria-label="搜索云端成果" placeholder="搜索文件、来源或会话" value={query} onChange={e => setQuery(e.target.value)} allowClear /><Button loading={busy} icon={<ReloadOutlined />} onClick={() => void load()}>刷新</Button></div>
  {error && <Alert type="error" title={error} showIcon />}
  <p className="artifact-archive-summary">{groups.size} 个会话 · 已加载 {files.length} 份文件</p>
  {groups.size ? <Collapse items={[...groups].map(([conversation, records]) => ({ key: conversation,
   label: <Space wrap><strong>{records[0].title}</strong><Tag>{records.length} 份文件</Tag></Space>,
   children: <><p className="artifact-session-id">会话：{conversation}</p><Collapse ghost items={Object.entries(names).flatMap(([kind, label]) => {
    const matches = records.filter(f => f.kind === kind);
    return matches.length ? [{ key: kind, label: `${label}（${matches.length}）`, children: <div className="artifact-file-list">{matches.map(file => <article key={file.id} className="artifact-file-row">
     <FileOutlined /><div className="artifact-file-description"><strong>{file.filename}</strong><small>{file.source} · {new Date(file.createdAt).toLocaleString('zh-CN')}{file.byteSize > 0 ? ` · ${(file.byteSize / 1024 / 1024).toFixed(2)} MB` : ''}</small></div>
     <Tag color={file.status === 'READY' ? 'green' : file.status === 'FAILED' ? 'red' : 'blue'}>{states[file.status]}</Tag>
     {file.status === 'READY' && <Space><Button loading={opening === file.id} onClick={() => void open(file)}>{['image', 'video', 'audio', 'pdf'].includes(file.kind) ? '预览' : '打开文件'}</Button><Button aria-label={`下载 ${file.filename}`} icon={<DownloadOutlined />} onClick={() => void open(file, true)} /></Space>}
     {file.status === 'FAILED' && <Button onClick={() => { void retryArtifact(file.id).then(() => load()).catch(e => setError(e instanceof Error ? e.message : '重试失败')); }}>重试转存</Button>}
    </article>)}</div> }] : [];
   })} /></>
  }))} /> : !error && <Empty description={query ? '没有找到匹配的文件' : '图片、视频和应用生成的文件将在完成后自动归档到这里'} />}
  {more && <Button loading={busy} onClick={() => void load(true)}>加载更多</Button>}
  <Modal title={preview?.file.filename} open={!!preview} onCancel={() => setPreview(undefined)} destroyOnHidden width={900} footer={<Button icon={<DownloadOutlined />} onClick={() => preview && void open(preview.file, true)}>下载文件</Button>}>
   {preview && <div className="artifact-media-preview">{preview.file.kind === 'image' ? <img src={preview.url} alt={preview.file.title} /> : preview.file.kind === 'video' ? <video src={preview.url} controls /> : preview.file.kind === 'audio' ? <audio src={preview.url} controls /> : <iframe title={preview.file.filename} src={preview.url} />}</div>}
  </Modal>
 </section>;
}
