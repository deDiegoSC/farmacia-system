import { formatPEN, Modal } from '../../../components/ui/DesignSystem';

interface Props {
  open: boolean;
  history: any[];
  onClose: () => void;
}

export default function PosCustomerHistoryModal({ open, history, onClose }: Props) {
  return (
    <Modal
      open={open}
      title="Historial de Compras del Cliente (F6)"
      subtitle="Últimos medicamentos dispensados al cliente seleccionado"
      onClose={onClose}
      maxWidth="max-w-2xl"
    >
      {history.length === 0 ? (
        <p className="text-xs text-slate-500 py-6 text-center">
          No se registran compras previas para este cliente.
        </p>
      ) : (
        <div className="max-h-[320px] overflow-y-auto">
          <table className="w-full text-left border-collapse text-xs">
            <thead>
              <tr className="border-b border-slate-200 dark:border-slate-700 text-slate-500">
                <th className="py-2 px-2">Fecha</th>
                <th className="py-2 px-2">Comprobante</th>
                <th className="py-2 px-2">Medicamento</th>
                <th className="py-2 px-2 text-right">Cant.</th>
                <th className="py-2 px-2 text-right">Importe</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200 dark:divide-slate-700">
              {history.map((h, i) => (
                <tr key={`${h.sale_id}-${h.product_name}-${i}`}>
                  <td className="py-2 px-2 tabular-nums">
                    {new Date(h.created_at).toLocaleDateString('es-PE')}
                  </td>
                  <td className="py-2 px-2 font-mono font-bold">{h.document_number}</td>
                  <td className="py-2 px-2 font-semibold text-slate-900 dark:text-white">
                    {h.product_name}
                  </td>
                  <td className="py-2 px-2 text-right tabular-nums">
                    {h.quantity_display} {h.unit_label}
                  </td>
                  <td className="py-2 px-2 text-right font-bold tabular-nums">
                    {formatPEN(h.line_total)}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </Modal>
  );
}
