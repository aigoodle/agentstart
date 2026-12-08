/** Module-owned Agent guidance; this does not grant server tool permissions. */
export interface AgentSkill {
    id: string;
    title: string;
    description: string;
    category: string;
    instructions: string;
    inputHint: string;
    pageId: string;
    order?: number;
}
export interface RegisteredAgentSkill extends AgentSkill { key: string; moduleId: string }
/** Only installed, explicitly selected registrations enter the request context. */
export function buildSkillInputs(catalog: readonly RegisteredAgentSkill[], selected: readonly string[]) {
    const ids = new Set(selected);
    return { selected_skills: catalog.filter(skill => ids.has(skill.key)).map(skill => ({
        id: skill.key, module_id: skill.moduleId, title: skill.title,
        instructions: skill.instructions, input_hint: skill.inputHint,
    })) };
}
