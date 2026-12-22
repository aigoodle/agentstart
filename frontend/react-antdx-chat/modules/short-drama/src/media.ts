import { useArtifactUrl } from '@agentstart/client/useArtifactUrl';
import watch from './assets/watch.webp';
import letter from './assets/letter.webp';
import postman from './assets/postman.webp';
import type { Shot } from './model';

const samples = { watch, letter, postman };
export const artifactPath = (id: string) => '/agent-start/artifacts/' + id + '/content';
export const localSource = (s: Shot) => s.image || (s.sample && samples[s.sample]);
export const useShotUrl = (s: Shot) => useArtifactUrl(s.media ? artifactPath(s.media.artifactId) : localSource(s));
