import React from 'react';
import { ShieldAlert } from 'lucide-react';
import { Modal } from '../../../components/ui/DesignSystem';
import { Presentation, Product } from '../../../types/pharmacy';

interface Props {
  open: boolean;
  pendingItem: { product: Product; presentation: Presentation; cartIndex?: number } | null;
  doctors: any[];
  doctorId: number;
  onDoctorIdChange: (id: number) => void;
  prescriptionCode: string;
  onPrescriptionCodeChange: (code: string) => void;
  patientDoc: string;
  onPatientDocChange: (doc: string) => void;
  patientName: string;
  onPatientNameChange: (name: string) => void;
  onClose: () => void;
  onSubmit: (e: React.FormEvent) => void;
}

export default function PosPsychotropicModal({
  open,
  pendingItem,
  doctors,
  doctorId,
  onDoctorIdChange,
  prescriptionCode,
  onPrescriptionCodeChange,
  patientDoc,
  onPatientDocChange,
  patientName,
  onPatientNameChange,
  onClose,
  onSubmit,
}: Props) {
  return (
    <Modal
      open={open}
      title="Control Obligatorio de Receta Médica — Medicamento Psicotrópico (DIGEMID)"
      subtitle={pendingItem ? `Medicamento: ${pendingItem.product.name}` : ''}
      onClose={onClose}
    >
      <form onSubmit={onSubmit} className="space-y-3 text-xs">
        <div className="p-2.5 rounded-lg bg-violet-50 dark:bg-violet-950/60 border border-violet-300 dark:border-violet-700 flex items-center gap-2 text-violet-900 dark:text-violet-200">
          <ShieldAlert className="w-4 h-4 text-violet-700 dark:text-violet-300 shrink-0" />
          <span>
            Este producto está sujeto a fiscalización sanitaria. No se puede dispensar sin registrar el CMP del médico, el código de receta y la identidad del paciente.
          </span>
        </div>

        <div>
          <label className="text-slate-700 dark:text-slate-300 font-bold block mb-1">
            Médico Prescriptor (Colegio Médico del Perú — CMP) *
          </label>
          <select
            required
            value={doctorId}
            onChange={(e) => onDoctorIdChange(Number(e.target.value))}
            className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-3 py-2 text-slate-900 dark:text-white font-semibold"
          >
            {doctors.map((d: any) => (
              <option key={d.id} value={d.id}>
                CMP {d.cmp_number} — {d.full_name} ({d.specialty})
              </option>
            ))}
          </select>
        </div>

        <div className="grid grid-cols-2 gap-2.5">
          <div>
            <label className="text-slate-700 dark:text-slate-300 font-bold block mb-1">
              N° / Código de Receta Especial *
            </label>
            <input
              type="text"
              required
              autoFocus
              value={prescriptionCode}
              onChange={(e) => onPrescriptionCodeChange(e.target.value)}
              placeholder="Ej. REC-2026-00412"
              className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-3 py-2 text-slate-900 dark:text-white font-mono uppercase"
            />
          </div>
          <div>
            <label className="text-slate-700 dark:text-slate-300 font-bold block mb-1">
              DNI / Doc. del Paciente *
            </label>
            <input
              type="text"
              required
              minLength={6}
              value={patientDoc}
              onChange={(e) => onPatientDocChange(e.target.value)}
              placeholder="8 dígitos (DNI/CE)"
              className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-3 py-2 text-slate-900 dark:text-white font-mono"
            />
          </div>
        </div>

        <div>
          <label className="text-slate-700 dark:text-slate-300 font-bold block mb-1">
            Apellidos y Nombres del Paciente *
          </label>
          <input
            type="text"
            required
            value={patientName}
            onChange={(e) => onPatientNameChange(e.target.value)}
            placeholder="Nombre completo del paciente en la receta"
            className="w-full bg-slate-50 dark:bg-slate-900 border border-slate-300 dark:border-slate-700 rounded-lg px-3 py-2 text-slate-900 dark:text-white uppercase"
          />
        </div>

        <div className="flex justify-end gap-2 pt-2 border-t border-slate-200 dark:border-slate-700">
          <button
            type="button"
            onClick={onClose}
            className="px-3 py-2 rounded-lg border border-slate-300 dark:border-slate-700 text-slate-700 dark:text-slate-300 font-semibold"
          >
            Cancelar (Esc)
          </button>
          <button
            type="submit"
            className="px-4 py-2 rounded-lg bg-violet-700 hover:bg-violet-800 text-white font-bold shadow-sm"
          >
            Registrar Receta y Agregar al Ticket
          </button>
        </div>
      </form>
    </Modal>
  );
}
