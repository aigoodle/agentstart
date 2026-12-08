import { useState } from 'react';
import { Avatar, Button, Form, Popconfirm, Segmented, Tag } from 'antd';
import {
    PlusOutlined,
    UserOutlined,
    EnvironmentOutlined,
    HeartOutlined,
    SkinOutlined,
    TeamOutlined,
    PictureOutlined,
    VideoCameraOutlined,
} from '@ant-design/icons';
import type { Character, DramaProject, LocationAsset } from './model';
import { invalidateShots, newCharacter, newScene, removeAsset } from './model';
import { Field, ReferenceImage } from './Fields';
export default function Assets({
    project: p,
    update,
    onError,
}: {
    project: DramaProject;
    update: (p: DramaProject) => void;
    onError: (s: string) => void;
}) {
    const [kind, setKind] = useState<'characters' | 'scenes'>('characters');
    const [selected, setSelected] = useState('');
    const item = p[kind].find((c) => c.id === selected) ?? p[kind][0];
    const patchCharacter = (patch: Partial<Character>) => {
        if (!item) return;
        update(
            invalidateShots(
                { ...p, characters: p.characters.map((c) => (c.id === item.id ? { ...c, ...patch } : c)) },
                'characters',
                item.id,
            ),
        );
    };
    const patchScene = (patch: Partial<LocationAsset>) => {
        if (!item) return;
        update(
            invalidateShots(
                { ...p, scenes: p.scenes.map((c) => (c.id === item.id ? { ...c, ...patch } : c)) },
                'scenes',
                item.id,
            ),
        );
    };
    const add = () => {
        if (p[kind].length >= (kind === 'characters' ? 50 : 100)) {
            onError('资产数量已达上限');
            return;
        }
        if (kind === 'characters') {
            const c = newCharacter();
            update({ ...p, characters: [...p.characters, c] });
            setSelected(c.id);
        } else {
            const s = newScene();
            update({ ...p, scenes: [...p.scenes, s] });
            setSelected(s.id);
        }
    };
    const character = item as Character;
    const scene = item as LocationAsset;
    const shotCount = p.episodes
        .flatMap((e) => e.shots)
        .filter((s) => (kind === 'characters' ? s.characterIds.includes(item?.id) : s.sceneId === item?.id)).length;
    return (
        <div className="sd-assets sd-split">
            <aside className="sd-list-panel">
                <div className="sd-assets-library-title">
                    <span>故事资产库</span>
                    <small>让每一集保持一致</small>
                </div>
                <Segmented<'characters' | 'scenes'>
                    block
                    value={kind}
                    onChange={(value) => setKind(value)}
                    options={[
                        { value: 'characters', label: `人物 ${p.characters.length}`, icon: <UserOutlined /> },
                        { value: 'scenes', label: `场景 ${p.scenes.length}`, icon: <EnvironmentOutlined /> },
                    ]}
                />
                <Button className="sd-add" type="dashed" block icon={<PlusOutlined />} onClick={add}>
                    新增{kind === 'characters' ? '人物' : '场景'}
                </Button>
                {p[kind].map((a, i) => (
                    <button
                        key={a.id}
                        className={`sd-list-item ${item?.id === a.id ? 'active' : ''}`}
                        onClick={() => setSelected(a.id)}
                    >
                        <Avatar
                            size={42}
                            shape="square"
                            src={kind === 'characters' ? (a as Character).image || undefined : undefined}
                            className={`sd-asset-avatar tone-${i % 4}`}
                            icon={kind === 'characters' ? <UserOutlined /> : <EnvironmentOutlined />}
                        />
                        <span>
                            <strong>{a.name || '未命名'}</strong>
                            <small>
                                {kind === 'characters'
                                    ? (a as Character).role || '待定义身份'
                                    : (a as LocationAsset).props || '待定义空间与道具'}
                            </small>
                        </span>
                    </button>
                ))}
                <div className="sd-library-note">
                    <TeamOutlined />
                    <p>人物与场景是共享资产。修改设定后，相关分镜会回到草稿，方便重新复核。</p>
                </div>
            </aside>
            <section className="sd-assets-detail">
                {item ? (
                    <>
                        <div className={`sd-asset-banner ${kind === 'scenes' ? 'is-scene' : ''}`}>
                            <div className="sd-asset-heading">
                                <span className="sd-asset-heading-icon">
                                    {kind === 'characters' ? <UserOutlined /> : <EnvironmentOutlined />}
                                </span>
                                <div>
                                    <div className="sd-asset-eyebrow">
                                        {kind === 'characters' ? '人物档案' : '场景设定'}
                                        <Tag color={kind === 'characters' ? 'purple' : 'cyan'}>
                                            {kind === 'characters' ? character.role || '身份待定义' : '共享场景'}
                                        </Tag>
                                    </div>
                                    <h1>{item.name || '未命名资产'}</h1>
                                    <p>
                                        {kind === 'characters'
                                            ? '从一个人的渴望出发，让故事里的每次选择都有理由。'
                                            : '定义空间、光线与道具，让观众相信故事发生的地方。'}
                                    </p>
                                </div>
                            </div>
                            <Popconfirm
                                title="删除此资产？"
                                description="镜头中的引用将被移除，相关镜头回到草稿。可撤销恢复。"
                                onConfirm={() => update(removeAsset(p, kind, item.id))}
                                okText="删除"
                                cancelText="取消"
                            >
                                <Button type="text" danger>
                                    删除{kind === 'characters' ? '人物' : '场景'}
                                </Button>
                            </Popconfirm>
                        </div>
                        {kind === 'characters' ? (
                            <div className="sd-character-form">
                                <Form component="div" layout="vertical" className="sd-character-sections" requiredMark>
                                    <section className="sd-form-section sd-section-blue">
                                        <div className="sd-form-section-title">
                                            <span>
                                                <TeamOutlined />
                                            </span>
                                            <div>
                                                <h2>身份与关系</h2>
                                                <p>他是谁，又与谁的命运相连？</p>
                                            </div>
                                        </div>
                                        <div className="sd-form-grid">
                                            <Field
                                                label="人物姓名"
                                                value={character.name}
                                                onChange={(name) => patchCharacter({ name })}
                                                maxLength={100}
                                                required
                                            />
                                            <Field
                                                label="身份 / 剧情定位"
                                                value={character.role}
                                                onChange={(role) => patchCharacter({ role })}
                                            />
                                        </div>
                                        <Field
                                            label="人物关系"
                                            value={character.relationship}
                                            onChange={(relationship) => patchCharacter({ relationship })}
                                            multiline
                                        />
                                    </section>
                                    <section className="sd-form-section sd-section-coral">
                                        <div className="sd-form-section-title">
                                            <span>
                                                <HeartOutlined />
                                            </span>
                                            <div>
                                                <h2>动机与弧光</h2>
                                                <p>让渴望推动行动，让选择带来改变。</p>
                                            </div>
                                        </div>
                                        <div className="sd-form-grid">
                                            <Field
                                                label="核心动机"
                                                value={character.motivation}
                                                onChange={(motivation) => patchCharacter({ motivation })}
                                                multiline
                                            />
                                            <Field
                                                label="人物弧光"
                                                value={character.arc}
                                                onChange={(arc) => patchCharacter({ arc })}
                                                multiline
                                            />
                                        </div>
                                    </section>
                                    <section className="sd-form-section sd-section-violet">
                                        <div className="sd-form-section-title">
                                            <span>
                                                <SkinOutlined />
                                            </span>
                                            <div>
                                                <h2>外观与表演</h2>
                                                <p>固定视觉与声音特征，贯穿每一个镜头。</p>
                                            </div>
                                        </div>
                                        <div className="sd-form-grid">
                                            <Field
                                                label="固定外观"
                                                value={character.appearance}
                                                onChange={(appearance) => patchCharacter({ appearance })}
                                                multiline
                                                required
                                                hint="年龄、发型、脸型及标志性特征。"
                                            />
                                            <Field
                                                label="服装与配饰"
                                                value={character.wardrobe}
                                                onChange={(wardrobe) => patchCharacter({ wardrobe })}
                                                multiline
                                            />
                                        </div>
                                        <Field
                                            label="声线与说话方式"
                                            value={character.voice}
                                            onChange={(voice) => patchCharacter({ voice })}
                                        />
                                    </section>
                                </Form>
                                <aside className="sd-character-reference">
                                    <div className="sd-character-poster">
                                        <span className="sd-poster-label">
                                            <PictureOutlined />
                                            人物视觉档案
                                        </span>
                                        {character.image ? (
                                            <img src={character.image} alt={character.name} />
                                        ) : (
                                            <div className="sd-character-silhouette">
                                                <UserOutlined />
                                                <span>等待你的角色登场</span>
                                            </div>
                                        )}
                                        <div className="sd-poster-caption">
                                            <strong>{character.name}</strong>
                                            <span>{character.role || '尚未定义身份'}</span>
                                        </div>
                                    </div>
                                    <div className="sd-reference-panel">
                                        <ReferenceImage
                                            label="人物参考图"
                                            image={character.image}
                                            onChange={(image) => patchCharacter({ image })}
                                            onError={onError}
                                        />
                                        <div className="sd-asset-facts">
                                            <span>
                                                <VideoCameraOutlined />
                                                已引用 <b>{shotCount}</b> 个镜头
                                            </span>
                                            <Tag color={character.image ? 'green' : 'gold'}>
                                                {character.image ? '已添加视觉参考' : '待添加视觉参考'}
                                            </Tag>
                                        </div>
                                        <p className="sd-note">
                                            建议上传清晰的正面人物设定图，在各集沿用同一组外观特征。
                                        </p>
                                    </div>
                                </aside>
                            </div>
                        ) : (
                            <Form component="div" layout="vertical" className="sd-scene-form">
                                <section className="sd-form-section sd-section-teal">
                                    <div className="sd-form-section-title">
                                        <span>
                                            <EnvironmentOutlined />
                                        </span>
                                        <div>
                                            <h2>空间与氛围</h2>
                                            <p>记录镜头之间需要保持一致的环境细节。</p>
                                        </div>
                                    </div>
                                    <Field
                                        label="场景名称"
                                        value={scene.name}
                                        onChange={(name) => patchScene({ name })}
                                        required
                                    />
                                    <Field
                                        label="空间、时间与光线"
                                        value={scene.description}
                                        onChange={(description) => patchScene({ description })}
                                        multiline
                                        hint="描述空间布局、主光方向和固定陈设。"
                                    />
                                </section>
                                <section className="sd-form-section sd-section-amber">
                                    <div className="sd-form-section-title">
                                        <span>
                                            <PictureOutlined />
                                        </span>
                                        <div>
                                            <h2>道具与叙事细节</h2>
                                            <p>一件物品，也可以成为故事的线索。</p>
                                        </div>
                                    </div>
                                    <Field
                                        label="关键道具"
                                        value={scene.props}
                                        onChange={(props) => patchScene({ props })}
                                        multiline
                                    />
                                    <Tag color="cyan">已引用 {shotCount} 个镜头</Tag>
                                </section>
                            </Form>
                        )}
                    </>
                ) : (
                    <div className="sd-empty">
                        <h2>先定义故事里的{kind === 'characters' ? '人物' : '场景'}</h2>
                        <p>新增一份档案，让人物与世界逐渐成形。</p>
                        <Button type="primary" icon={<PlusOutlined />} onClick={add}>
                            新增资产
                        </Button>
                    </div>
                )}
            </section>
        </div>
    );
}
