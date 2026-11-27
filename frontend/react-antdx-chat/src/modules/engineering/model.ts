export interface Material {
    id: string;
    name: string;
    density: number;
    price: number;
}
export const materials: Material[] = [
    { id: "6061", name: "铝合金 6061-T6", density: 2.7, price: 36 },
    { id: "45", name: "45 钢", density: 7.85, price: 6.8 },
    { id: "304", name: "不锈钢 304", density: 7.93, price: 22.5 },
];
export const part = {
    number: "JX-2048-A",
    name: "电机安装座",
    width: 120,
    height: 80,
    depth: 20,
    holes: 4,
    pocket: 1,
    volume: 155000,
    revision: "A.2",
};
export interface QuoteInput {
    quantity: number;
    material: string;
    hourlyRate: number;
    margin: number;
    minutes: number;
    setup: number;
    finish: number;
}
export const defaultQuote: QuoteInput = {
    quantity: 80,
    material: "6061",
    hourlyRate: 180,
    margin: 25,
    minutes: 15,
    setup: 220,
    finish: 12,
};
export function calculateQuote(input: QuoteInput) {
    const material = materials.find((item) => item.id === input.material);
    if (
        !material ||
        !Number.isInteger(input.quantity) ||
        input.quantity < 1 ||
        input.quantity > 100000 ||
        ![
            input.hourlyRate,
            input.margin,
            input.minutes,
            input.setup,
            input.finish,
        ].every(Number.isFinite) ||
        input.margin < 0 ||
        input.margin >= 95 ||
        input.hourlyRate < 0 ||
        input.minutes <= 0 ||
        input.setup < 0 ||
        input.finish < 0
    )
        throw new Error(
            "请检查批量、工时、费率和毛利率；批量需为正整数，毛利率需小于 95%。",
        );
    const round = (value: number) =>
        Math.round((value + Number.EPSILON) * 100) / 100;
    const stockKg =
        ((part.width * part.height * part.depth) / 1000000) * material.density;
    const materialCost = round(stockKg * material.price * 1.15);
    const machining = round((input.minutes / 60) * input.hourlyRate);
    const setup = round(input.setup / input.quantity);
    const inspection = 3.5;
    const cost = round(
        materialCost + machining + setup + input.finish + inspection,
    );
    const unit = round(cost / (1 - input.margin / 100));
    return {
        material,
        stockKg,
        materialCost,
        machining,
        setup,
        inspection,
        cost,
        unit,
        total: round(unit * input.quantity),
    };
}
export function quoteCsv(input: QuoteInput) {
    const quote = calculateQuote(input);
    return (
        "\uFEFF演示报价草稿（未对外发送）\n图号,名称,材料,批量,单件成本,目标毛利率,单价,总价\n" +
        [
            part.number,
            part.name,
            quote.material.name,
            input.quantity,
            quote.cost.toFixed(2),
            `${input.margin}%`,
            quote.unit.toFixed(2),
            quote.total.toFixed(2),
        ].join(",")
    );
}
