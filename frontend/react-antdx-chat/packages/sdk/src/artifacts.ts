/** Stored file reference shared by node outputs, conversations and enterprise apps. URLs never contain expiring access tickets. */
export interface ArtifactFile {
 artifactId: string; filename: string; kind: string; mimeType: string; byteSize: number;
 status: 'READY'; url: string; previewUrl: string; downloadUrl: string;
}
