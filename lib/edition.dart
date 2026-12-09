const readForgeEdition = int.fromEnvironment(
  'READFORGE_EDITION',
  defaultValue: 4,
);
const editionLabels = <int, String>{
  1: 'Smart Reader',
  2: 'Study Assistant',
  3: 'Voice Lecturer',
  4: 'Learning Platform',
};
