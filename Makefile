# k3d demo stand (vault note 19 §10, BL-40, NFR-005). Every target is a step of k8s/scripts/stand.sh.
#   make demo-up                    full overlay `local` from an empty cluster, prints per-step timings
#   make demo-up OVERLAY=local-lite 16 GB machines
OVERLAY ?= local
STAND := k8s/scripts/stand.sh

.PHONY: demo-up cluster-up secrets images deploy wait smoke gh-cache cluster-stop cluster-start cluster-down
demo-up:       ; $(STAND) up $(OVERLAY)
cluster-up:    ; $(STAND) cluster-up
secrets:       ; $(STAND) secrets $(OVERLAY)
images:        ; $(STAND) images $(OVERLAY)
deploy:        ; $(STAND) deploy $(OVERLAY)
wait:          ; $(STAND) wait
smoke:         ; $(STAND) smoke
gh-cache:      ; $(STAND) gh-cache   # once: OSM extract + JAR from the dev compose volume
cluster-stop:  ; $(STAND) stop
cluster-start: ; $(STAND) start
cluster-down:  ; $(STAND) down
