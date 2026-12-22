import { DislikeFilled, DislikeOutlined, LikeFilled, LikeOutlined, ReloadOutlined } from '@ant-design/icons';
import { Button, Tooltip, Typography } from 'antd';
import { useState } from 'react';
import { answerKey, getVote, saveVote, type Vote } from './message-feedback';
import { useAgentSession } from './session';

interface FooterProps {
    id?: string | number;
    content: string;
    status?: string;
}

function VoteButtons({ storageId }: { storageId: string }) {
    const [vote, setVote] = useState(() => getVote(storageId));
    const toggle = (value: Vote) => {
        const next = vote === value ? undefined : value;
        setVote(next);
        saveVote(storageId, next);
    };
    return <>
        <Tooltip title={vote === 'like' ? '取消点赞' : '点赞'}>
            <Button type="text" aria-label="点赞" aria-pressed={vote === 'like'} onClick={() => toggle('like')}
                icon={vote === 'like' ? <LikeFilled /> : <LikeOutlined />} />
        </Tooltip>
        <Tooltip title={vote === 'dislike' ? '取消点踩' : '点踩'}>
            <Button type="text" aria-label="点踩" aria-pressed={vote === 'dislike'} onClick={() => toggle('dislike')}
                icon={vote === 'dislike' ? <DislikeFilled /> : <DislikeOutlined />} />
        </Tooltip>
    </>;
}

export function AnswerActions({ turn, content, status, retry, busy }: Omit<FooterProps, 'id'> & {
    turn: string;
    retry?: () => void;
    busy?: boolean;
}) {
    if (status === 'updating' || status === 'loading') return null;
    const label = status === 'error' ? '重试' : '重新生成';
    const key = answerKey(turn, content);
    return <div className="message-actions" role="group" aria-label="回答操作">
        {!!content && <Typography.Text className="message-copy" copyable={{ text: content, tooltips: ['复制回答', '已复制'] }} />}
        {retry && <Tooltip title={label}>
            <Button type="text" disabled={busy} aria-label={label} icon={<ReloadOutlined />} onClick={retry} />
        </Tooltip>}
        {(content || retry) && <span className="message-action-divider" aria-hidden="true" />}
        <VoteButtons key={key} storageId={key} />
    </div>;
}

export default function BubbleFooter({ id, content, status }: FooterProps) {
    const { curConversation, resolveConversationId, messages, onReload, isRequesting } = useAgentSession();
    if (id == null) return null;
    const index = messages.findIndex(item => item.id === id);
    const turn = resolveConversationId(curConversation) + '-' + (index < 0 ? id : index);
    return <AnswerActions turn={turn} content={content} status={status} retry={() => onReload(id, {})} busy={isRequesting} />;
}
