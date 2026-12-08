import { message } from 'antd';

export function useStorageNotice() {
  const [notice, holder] = message.useMessage();
  const safe = (action: () => void) => {
    try { action(); }
    catch { void notice.error('无法保存，请检查浏览器存储空间或隐私设置。'); }
  };
  return { safe, holder };
}
