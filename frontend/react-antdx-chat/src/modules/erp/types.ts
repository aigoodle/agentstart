export type ErpView =
    | "overview"
    | "inventory"
    | "suppliers"
    | "sales"
    | "purchases"
    | "customers";
export type Tone = "cyan" | "amber" | "green" | "slate" | "red";
export interface InventoryItem {
    id: string;
    name: string;
    spec: string;
    warehouse: string;
    stock: number;
    reserved: number;
    safety: number;
    unit: string;
    price: number;
    supplier: string;
}
export interface Supplier {
    id: string;
    name: string;
    category: string;
    contact: string;
    leadDays: number;
    onTime: number;
    status: string;
}
export interface SalesOrder {
    id: string;
    customer: string;
    product: string;
    quantity: number;
    amount: number;
    date: string;
    due: string;
    status: string;
    risk: boolean;
}
export interface PurchaseOrder {
    id: string;
    supplier: string;
    product: string;
    quantity: number;
    amount: number;
    due: string;
    status: string;
}
export interface Customer {
    id: string;
    name: string;
    industry: string;
    contact: string;
    orders: number;
    receivable: number;
    status: string;
}
export interface ResourceRecord {
    id: string;
    name: string;
    fields: Record<string, string | number>;
    status: string;
    tone: Tone;
    prompt: string;
}
export interface ResourceColumn {
    key: string;
    label: string;
    numeric?: boolean;
}
export interface ResourceDefinition {
    title: string;
    description: string;
    search: string;
    columns: ResourceColumn[];
    records: ResourceRecord[];
    filters: string[];
}
export interface AgentPlan {
    kind:
        | "replenishment"
        | "sales"
        | "supplier"
        | "purchase"
        | "customer"
        | "overview";
    question: string;
    title: string;
    summary: string;
    steps: string[];
    facts: { label: string; value: string }[];
    action: string;
    draftTitle: string;
    draftItems: { name: string; detail: string }[];
}
export interface ErpDraft {
    id: string;
    title: string;
    createdAt: string;
    items: AgentPlan["draftItems"];
}
