# Collaborative Undo/Redo Model for Rich-Text and Linked Data Spans

Type: grilling
Status: unclaimed
Blocked by: 01

## Question

How should local and collaborative undo/redo be modeled over Fugue's tree structure when operations mutate both character sequences and zero-length style anchors, ensuring that reverting formatting or semantic spans does not accidentally revert concurrent edits by other peers or corrupt entity boundaries?
