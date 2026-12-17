import { API_URL } from "@/shared/config";
import { saveDeleteKey } from "@/shared/deleteKeys";

type UploadOptions = {
  file: File;
  name: string;
  onProgress?: (fraction: number) => void;
};

// Pixel size of an image file, or null if the browser can't decode it
async function measureImage(file: File): Promise<{ width: number; height: number } | null> {
  try {
    const bitmap = await createImageBitmap(file);
    const size = { width: bitmap.width, height: bitmap.height };
    bitmap.close();
    return size;
  } catch {
    return null;
  }
}

// The server's own explanation ("Only JPG, PNG...") if it sent one.
function failureMessage(xhr: XMLHttpRequest): string {
  try {
    const { error } = JSON.parse(xhr.responseText);
    if (xhr.status < 500 && typeof error === "string" && error) return error;
  } catch {
    // not JSON
  }
  return `Upload failed (${xhr.status})`;
}

// Remembers the key that lets this browser delete the image. The .NET backend doesn't send one.
function rememberDeleteKey(xhr: XMLHttpRequest) {
  try {
    const { image, deleteKey } = JSON.parse(xhr.responseText);
    if (image && deleteKey) saveDeleteKey(image.id, deleteKey);
  } catch {
    // not JSON
  }
}

// XMLHttpRequest instead of fetch because fetch can't report upload progress.
export async function uploadImage({ file, name, onProgress }: UploadOptions): Promise<void> {
  const size = await measureImage(file);

  return new Promise((resolve, reject) => {
    const form = new FormData();
    form.append("file", file);
    form.append("imageName", name);
    form.append("imagePath", "/"); // required by the .NET backend, ignored by Spring
    // Also only for the .NET backend; Spring measures the image itself.
    if (size) {
      form.append("width", String(size.width));
      form.append("height", String(size.height));
    }

    const xhr = new XMLHttpRequest();
    xhr.open("POST", `${API_URL}/api/upload`);
    xhr.upload.onprogress = (event) => {
      if (event.lengthComputable) onProgress?.(event.loaded / event.total);
    };
    xhr.onload = () => {
      if (xhr.status < 200 || xhr.status >= 300) return reject(new Error(failureMessage(xhr)));
      rememberDeleteKey(xhr);
      resolve();
    };
    xhr.onerror = () => reject(new Error("Could not reach the server"));
    xhr.send(form);
  });
}
