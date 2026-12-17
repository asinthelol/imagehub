import { API_URL } from "@/shared/config";
import { forgetDeleteKey, getDeleteKey } from "@/shared/deleteKeys";

export async function deleteImage(id: number): Promise<void> {
  const key = getDeleteKey(id);
  const response = await fetch(`${API_URL}/api/images/${id}`, {
    method: "DELETE",
    headers: key ? { "X-Delete-Key": key } : undefined, // the .NET backend has no keys
  });
  if (!response.ok) throw new Error("Failed to delete image");
  forgetDeleteKey(id);
}
