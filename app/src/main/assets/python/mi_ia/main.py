from cerebro import cargar, pensar, aprender

memoria = cargar()
print("Tu bebé despertó. Escribe 'salir' para terminar.\n")

while True:
    tu = input("Tú: ")
    if tu.lower() == "salir":
        break
    respuesta = pensar(memoria, tu)
    if respuesta:
        print("Bebé:", respuesta)
    else:
        print("Bebé: No sé qué responder a eso. ¿Qué debo decir?")
        ensenanza = input("Enséñame: ")
        aprender(memoria, tu, ensenanza)
        print("Bebé: Ya aprendí. Pregúntame otra vez.")
