import { Button, Modal } from "@yak-ops/yak-ui";
import type { ReactNode } from "react";

export function ConfirmModal({
  open,
  title,
  description,
  confirmText = "删除",
  pending = false,
  onCancel,
  onConfirm,
}: {
  open: boolean;
  title: ReactNode;
  description: ReactNode;
  confirmText?: string;
  pending?: boolean;
  onCancel: () => void;
  onConfirm: () => void;
}) {
  return (
    <Modal
      open={open}
      onClose={onCancel}
      title={title}
      footer={
        <div className="flex justify-end gap-2">
          <Button size="sm" variant="secondary" isDisabled={pending} onClick={onCancel}>
            取消
          </Button>
          <Button size="sm" variant="danger" isPending={pending} onClick={onConfirm}>
            {confirmText}
          </Button>
        </div>
      }
    >
      <div className="text-sm leading-6 text-black/65">{description}</div>
    </Modal>
  );
}
