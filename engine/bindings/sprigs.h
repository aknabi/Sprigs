#ifndef SPRIGS_ENGINE_H
#define SPRIGS_ENGINE_H
// Both strings contain private material. Never log them or pass them to a relay.
char *sprigs_transition(const char *input);
void sprigs_free(char *result);
#endif
