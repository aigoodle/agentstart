import { BookOutlined, BulbOutlined, EditOutlined, ExperimentOutlined, FileTextOutlined, FundProjectionScreenOutlined, HeartOutlined, ReadOutlined, SmileOutlined, SolutionOutlined, SoundOutlined, TeamOutlined, ThunderboltOutlined } from "@ant-design/icons";
import type { PromptsProps } from "@ant-design/x";
import locale from "@agentstart/sdk/locale";
import type { WorkspaceTemplate } from "@agentstart/sdk/workspace";

const ROLE_PROMPT_GROUPS: Array<{
    key: string;
    title: string;
    accent: string;
    items: NonNullable<PromptsProps["items"]>;
}> = [
    {
        key: "teacher",
        title: locale.promptsTeacherTitle,
        accent: "from-sky-50 to-blue-50 border-sky-100 dark:from-sky-950/40 dark:to-blue-950/40 dark:border-sky-900",
        items: [
            {
                key: "teacher-1",
                icon: <BookOutlined className="text-sky-500" />,
                label: locale.promptTeacher_1_label,
                description: locale.promptTeacher_1_desc,
            },
            {
                key: "teacher-2",
                icon: <ExperimentOutlined className="text-sky-500" />,
                label: locale.promptTeacher_2_label,
                description: locale.promptTeacher_2_desc,
            },
            {
                key: "teacher-3",
                icon: <EditOutlined className="text-sky-500" />,
                label: locale.promptTeacher_3_label,
                description: locale.promptTeacher_3_desc,
            },
            {
                key: "teacher-4",
                icon: <FundProjectionScreenOutlined className="text-sky-500" />,
                label: locale.promptTeacher_4_label,
                description: locale.promptTeacher_4_desc,
            },
        ],
    },
    {
        key: "leader",
        title: locale.promptsLeaderTitle,
        accent: "from-violet-50 to-fuchsia-50 border-violet-100 dark:from-violet-950/40 dark:to-fuchsia-950/40 dark:border-violet-900",
        items: [
            {
                key: "leader-1",
                icon: <FileTextOutlined className="text-violet-500" />,
                label: locale.promptLeader_1_label,
                description: locale.promptLeader_1_desc,
            },
            {
                key: "leader-2",
                icon: <SoundOutlined className="text-violet-500" />,
                label: locale.promptLeader_2_label,
                description: locale.promptLeader_2_desc,
            },
            {
                key: "leader-3",
                icon: <SolutionOutlined className="text-violet-500" />,
                label: locale.promptLeader_3_label,
                description: locale.promptLeader_3_desc,
            },
        ],
    },
    {
        key: "student",
        title: locale.promptsStudentTitle,
        accent: "from-emerald-50 to-teal-50 border-emerald-100 dark:from-emerald-950/40 dark:to-teal-950/40 dark:border-emerald-900",
        items: [
            {
                key: "student-1",
                icon: <ReadOutlined className="text-emerald-500" />,
                label: locale.promptStudent_1_label,
                description: locale.promptStudent_1_desc,
            },
            {
                key: "student-2",
                icon: <BulbOutlined className="text-emerald-500" />,
                label: locale.promptStudent_2_label,
                description: locale.promptStudent_2_desc,
            },
            {
                key: "student-3",
                icon: <ThunderboltOutlined className="text-emerald-500" />,
                label: locale.promptStudent_3_label,
                description: locale.promptStudent_3_desc,
            },
        ],
    },
    {
        key: "parent",
        title: locale.promptsParentTitle,
        accent: "from-rose-50 to-orange-50 border-rose-100 dark:from-rose-950/40 dark:to-orange-950/40 dark:border-rose-900",
        items: [
            {
                key: "parent-1",
                icon: <TeamOutlined className="text-rose-500" />,
                label: locale.promptParent_1_label,
                description: locale.promptParent_1_desc,
            },
            {
                key: "parent-2",
                icon: <SmileOutlined className="text-rose-500" />,
                label: locale.promptParent_2_label,
                description: locale.promptParent_2_desc,
            },
            {
                key: "parent-3",
                icon: <HeartOutlined className="text-rose-500" />,
                label: locale.promptParent_3_label,
                description: locale.promptParent_3_desc,
            },
        ],
    },
];


export const workspaceTemplates: WorkspaceTemplate[] = ROLE_PROMPT_GROUPS.flatMap((group) =>
    group.items.map((item) => ({
        key: String(item.key),
        title: typeof item.label === "string" ? item.label : "",
        description: typeof item.description === "string" ? item.description : "",
        category: group.title.replace(/^\S+\s*/, ""),
        icon: item.icon,
    })),
);
